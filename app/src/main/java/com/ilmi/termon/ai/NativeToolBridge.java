package com.ilmi.termon.ai;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Jembatan native tool calling (OpenAI-compatible `tools` / `tool_calls`).
 *
 * Model memanggil tool dengan argumen terstruktur. Setiap tool_call diubah
 * kembali menjadi teks perintah yang dipahami AgentToolParser (format lama
 * [[RUN]] dengan blok write/patch berakhir <<<END>>>). Isi file tidak
 * pernah dipecah per baris, sehingga aman untuk kode multi-baris.
 *
 * Aktif secara default. Hanya dipakai di jalur non-streaming, dan hanya untuk
 * panggilan agen yang boleh memakai CLI tools.
 */
public final class NativeToolBridge {
    /** Feature flag global. Aktif: migrasi ke native tool calling sudah diminta. Matikan di sini untuk kembali ke jalur [[RUN]] teks. */
    public static volatile boolean enabled = true;

    /** Aktif hanya untuk satu panggilan agen di thread ini. */
    private static final ThreadLocal<Boolean> ACTIVE = ThreadLocal.withInitial(() -> false);

    private NativeToolBridge() {}

    public static boolean enabled() {
        return enabled;
    }

    public static void setActive(boolean on) {
        ACTIVE.set(on);
    }

    public static boolean active() {
        return enabled && ACTIVE.get();
    }

    private static JSONObject prop(String type, String desc) throws Exception {
        return new JSONObject().put("type", type).put("description", desc);
    }

    private static JSONObject fn(String name, String desc, JSONObject props, String... required) throws Exception {
        JSONArray req = new JSONArray();
        for (String r : required) req.put(r);
        JSONObject params = new JSONObject()
            .put("type", "object")
            .put("properties", props)
            .put("required", req);
        JSONObject f = new JSONObject().put("name", name).put("description", desc).put("parameters", params);
        return new JSONObject().put("type", "function").put("function", f);
    }

    /** Schema tools untuk dikirim ke provider. */
    public static JSONArray schema() throws Exception {
        JSONArray tools = new JSONArray();
        tools.put(fn("outline", "Peta struktur file kode (kelas/fungsi) sebelum membaca.",
            new JSONObject().put("path", prop("string", "Path file relatif")), "path"));
        tools.put(fn("read", "Baca file dengan rentang baris. Gunakan blok 150-400 baris.",
            new JSONObject()
                .put("path", prop("string", "Path file relatif"))
                .put("start", prop("integer", "Baris awal, mulai dari 1"))
                .put("end", prop("integer", "Baris akhir")),
            "path"));
        tools.put(fn("grep", "Cari kata atau pola di file atau folder.",
            new JSONObject()
                .put("pattern", prop("string", "Kata atau pola yang dicari"))
                .put("path", prop("string", "File atau folder tujuan")),
            "pattern", "path"));
        tools.put(fn("find", "Cari file berdasarkan nama atau pola.",
            new JSONObject().put("pattern", prop("string", "Pola nama file")), "pattern"));
        tools.put(fn("write", "Tulis ulang file penuh dengan isi baru. Kirim isi apa adanya, multi-baris diizinkan.",
            new JSONObject()
                .put("path", prop("string", "Path file relatif"))
                .put("content", prop("string", "Isi file lengkap")),
            "path", "content"));
        tools.put(fn("patch", "Ubah bagian tertentu file: ganti teks search dengan replace. search harus persis ada di file.",
            new JSONObject()
                .put("path", prop("string", "Path file relatif"))
                .put("search", prop("string", "Teks lama yang persis ada di file"))
                .put("replace", prop("string", "Teks pengganti")),
            "path", "search", "replace"));
        tools.put(fn("check_code", "Periksa kode file setelah write atau patch. Wajib PASS sebelum selesai.",
            new JSONObject().put("path", prop("string", "Path file relatif")), "path"));
        tools.put(fn("rollback", "Kembalikan file ke versi sebelumnya.",
            new JSONObject().put("path", prop("string", "Path file relatif")), "path"));
        tools.put(fn("run_tool", "Jalankan tool agen lain yang belum punya fungsi khusus. Isi command dengan teks perintah tool, sama seperti format lama.",
            new JSONObject().put("command", prop("string", "Teks perintah tool, contoh: ls, zip out.zip src")),
            "command"));
        return tools;
    }

    /** Ubah satu tool_call menjadi teks perintah untuk AgentToolParser. Null jika tidak valid. */
    public static String toRunLine(JSONObject toolCall) {
        if (toolCall == null) return null;
        JSONObject fn = toolCall.optJSONObject("function");
        if (fn == null) return null;
        String name = fn.optString("name", "").trim();
        JSONObject a;
        try {
            a = new JSONObject(fn.optString("arguments", "{}"));
        } catch (Exception e) {
            return null;
        }
        String cmd;
        switch (name) {
            case "outline":
            case "check_code":
            case "rollback":
                cmd = name + " " + a.optString("path", "").trim();
                break;
            case "read": {
                String range = "";
                if (a.has("start") && a.has("end")) {
                    range = " " + a.optInt("start", 1) + "-" + a.optInt("end", 1);
                }
                cmd = "read " + a.optString("path", "").trim() + range;
                break;
            }
            case "grep":
                cmd = "grep " + a.optString("pattern", "").trim() + " " + a.optString("path", "").trim();
                break;
            case "find":
                cmd = "find " + a.optString("pattern", "").trim();
                break;
            case "write": {
                String path = a.optString("path", "").trim();
                String content = a.optString("content", "");
                if (path.isEmpty() || content.isEmpty()) return null;
                return "[[RUN]] write " + path + "\n" + content + "\n<<<END>>>";
            }
            case "patch": {
                String path = a.optString("path", "").trim();
                String search = a.optString("search", "");
                String replace = a.optString("replace", "");
                if (path.isEmpty() || search.isEmpty()) return null;
                return "[[RUN]] patch " + path + "\n<<<SEARCH>>>\n" + search + "\n<<<REPLACE>>>\n" + replace + "\n<<<END>>>";
            }
            case "run_tool":
                cmd = a.optString("command", "").trim();
                break;
            default:
                return null;
        }
        cmd = cmd.trim();
        if (cmd.isEmpty() || cmd.equals(name)) return null;
        return "[[RUN]] " + cmd;
    }

    /**
     * Dari body respons non-streaming: jika ada tool_calls, kembalikan teks (jika ada)
     * diikuti baris [[RUN]]. Jika tidak ada, kembalikan fallbackText apa adanya.
     */
    public static String replyFromRaw(String raw, String fallbackText) {
        if (raw == null || raw.isEmpty()) return fallbackText;
        try {
            JSONObject root = new JSONObject(raw);
            JSONObject msg = root.getJSONArray("choices").getJSONObject(0).getJSONObject("message");
            JSONArray calls = msg.optJSONArray("tool_calls");
            if (calls == null || calls.length() == 0) return fallbackText;
            StringBuilder sb = new StringBuilder();
            String content = msg.isNull("content") ? "" : msg.optString("content", "").trim();
            if (!content.isEmpty()) sb.append(content).append('\n');
            int added = 0;
            for (int i = 0; i < calls.length(); i++) {
                String line = toRunLine(calls.optJSONObject(i));
                if (line != null) {
                    sb.append(line).append('\n');
                    added++;
                }
            }
            if (added == 0) return fallbackText;
            return sb.toString().trim();
        } catch (Exception e) {
            return fallbackText;
        }
    }
}
