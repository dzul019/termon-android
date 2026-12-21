package com.ilmi.termon.agent;

import android.content.Context;
import android.os.PowerManager;
import com.ilmi.termon.Logger;
import com.ilmi.termon.service.TermonAccessibilityService;
import com.ilmi.termon.ai.WorkerAI;
import com.ilmi.termon.config.AIConfig;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Locale;
import java.util.Date;
import java.text.SimpleDateFormat;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

final class AgentToolParser {
    private AgentToolParser() {}

    private static String clipStepArg(String s) {
        if (s == null) return "";
        String t = s.replaceAll("\\s+", " ").trim();
        return t.length() > 34 ? t.substring(0, 31) + "..." : t;
    }

    private static String stripLinePrefix(String raw) {
        if (raw == null) return "";
        return raw.trim().replaceAll("^(?:\\d+\\.\\s*|[\\-*>`]+\\s*)+", "").replaceAll("[`*\\s]+$", "");
    }

    private static String trimBlankEdgeLines(String s) {
        if (s == null || s.isEmpty()) return "";
        String[] parts = s.split("\\r?\\n", -1);
        int start = 0;
        while (start < parts.length && parts[start].trim().isEmpty()) start++;
        int end = parts.length - 1;
        while (end >= start && parts[end].trim().isEmpty()) end--;
        if (start > end) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = start; i <= end; i++) {
            if (i > start) sb.append("\n");
            sb.append(parts[i]);
        }
        return sb.toString();
    }

    static void compressPreviousToolBlocks(StringBuilder userTurn) {
        if (userTurn == null || userTurn.length() == 0) return;
        String s = userTurn.toString();
        Pattern p = Pattern.compile("\\[Hasil tool ([^\\]]+)\\][\\s\\S]*?\\[/Hasil tool\\]");
        Matcher m = p.matcher(s);
        StringBuffer sb = new StringBuffer();
        boolean changed = false;
        while (m.find()) {
            changed = true;
            String label = m.group(1);
            m.appendReplacement(sb, Matcher.quoteReplacement("[Ringkasan langkah sebelumnya: " + label + " selesai]"));
        }
        if (changed) {
            m.appendTail(sb);
            userTurn.setLength(0);
            userTurn.append(sb.toString());
        }
    }

    static List<String> extractToolCalls(String reply) {
        List<String> cmds = new ArrayList<>();
        if (reply == null) return cmds;
        String[] lines = reply.split("\r?\n");
        for (int i = 0; i < lines.length; i++) {
            String t = stripLinePrefix(lines[i]);
            int idx = t.startsWith("[[RUN]]") ? 0 : (t.startsWith("TOOL_CALL:") ? 0 : -1);
            int prefixLen = t.startsWith("[[RUN]]") ? 7 : 10;
            if (idx >= 0) {
                String cmd = t.substring(idx + prefixLen).trim().replaceAll("^`+|`+$", "").trim();
                if (cmd.isEmpty()) {
                    int k = i + 1;
                    while (k < lines.length) {
                        String sub = stripLinePrefix(lines[k]);
                        if (sub.equalsIgnoreCase("[[/RUN]]") || sub.equals("<<<END>>>")) { k++; break; }
                        if (sub.startsWith("[[RUN]]") || sub.startsWith("TOOL_CALL:")) break;
                        if (!sub.isEmpty()) cmds.add(sub);
                        k++;
                    }
                    i = Math.max(i, k - 1);
                    continue;
                }
                String lowCmd = cmd.toLowerCase(Locale.ROOT);
                if (lowCmd.startsWith("write ") && cmd.contains("|||")) {
                    int sepIdx = cmd.indexOf("|||");
                    String fname = cmd.substring(6, sepIdx).trim();
                    String firstPart = cmd.substring(sepIdx + 3);
                    if (fname.isEmpty()) {
                        cmds.add("__MALFORMED_TOOL__:write");
                        continue;
                    }
                    boolean hasEndAhead = false;
                    for (int scan = i + 1; scan < lines.length; scan++) {
                        String st = stripLinePrefix(lines[scan]);
                        if (st.equals("<<<END>>>")) {
                            hasEndAhead = true;
                            break;
                        }
                        if (st.startsWith("[[RUN]]") || st.startsWith("TOOL_CALL:")) {
                            break;
                        }
                    }
                    if (hasEndAhead) {
                        StringBuilder content = new StringBuilder();
                        if (!firstPart.isEmpty()) content.append(firstPart);
                        int j = i + 1;
                        boolean hitEnd = false;
                        for (; j < lines.length; j++) {
                            String ln = lines[j];
                            if (ln.trim().equals("<<<END>>>")) {
                                hitEnd = true;
                                break;
                            }
                            if (content.length() > 0) content.append("\n");
                            content.append(ln);
                        }
                        i = hitEnd ? j : Math.max(i, j - 1);
                        String body = trimBlankEdgeLines(content.toString());
                        if (!body.isEmpty()) {
                            cmds.add("write " + fname + "|||" + body);
                        } else {
                            cmds.add("__MALFORMED_TOOL__:write " + fname);
                        }
                    } else if (firstPart.trim().isEmpty()) {
                        cmds.add("__MALFORMED_TOOL__:write " + fname);
                    } else {
                        cmds.add(cmd);
                    }
                    continue;
                }
                if (lowCmd.startsWith("patch ") && cmd.contains("|||")) {
                    String[] pp = cmd.substring(6).split("\\|\\|\\|", 3);
                    if (pp.length == 3 && !pp[0].trim().isEmpty() && !pp[1].isEmpty()) {
                        cmds.add("patch " + pp[0].trim() + "|||" + pp[1] + "<<<REPLACE>>>" + pp[2]);
                        continue;
                    }
                }
                if (lowCmd.startsWith("write ")) {
                    String rest = cmd.substring(6).trim();
                    String[] hp = rest.split("\\s+", 2);
                    String fname = hp[0];
                    if (fname.isEmpty()) {
                        cmds.add("__MALFORMED_TOOL__:write");
                        continue;
                    }
                    StringBuilder content = new StringBuilder();
                    if (hp.length > 1 && !hp[1].trim().isEmpty()) {
                        content.append(hp[1]);
                    }
                    boolean hasEndAhead = false;
                    for (int scan = i + 1; scan < lines.length; scan++) {
                        String st = stripLinePrefix(lines[scan]);
                        if (st.equals("<<<END>>>")) {
                            hasEndAhead = true;
                            break;
                        }
                        if (st.startsWith("[[RUN]]") || st.startsWith("TOOL_CALL:")) {
                            break;
                        }
                    }
                    boolean inFence = false;
                    boolean hitEnd = false;
                    int j = i + 1;
                    for (; j < lines.length; j++) {
                        String ln = lines[j];
                        String lnt = ln.trim();
                        String lnp = stripLinePrefix(ln);
                        if (lnt.equals("<<<END>>>")) {
                            hitEnd = true;
                            break;
                        }
                        if (!hasEndAhead && !inFence && (lnp.startsWith("TOOL_CALL:") || lnp.startsWith("[[RUN]]"))) break;
                        if (lnt.startsWith("```")) {
                            if (!inFence && content.length() == 0) { inFence = true; continue; }
                            if (inFence && !hasEndAhead) break;
                            if (inFence && hasEndAhead) {
                                int nxt = j + 1;
                                while (nxt < lines.length && lines[nxt].trim().isEmpty()) nxt++;
                                if (nxt < lines.length && lines[nxt].trim().equals("<<<END>>>")) {
                                    continue;
                                }
                            }
                        }
                        if (content.length() > 0) content.append("\n");
                        content.append(ln);
                    }
                    i = hitEnd ? j : Math.max(i, j - 1);
                    String body = trimBlankEdgeLines(content.toString());
                    if (!body.isEmpty()) {
                        cmds.add("write " + fname + "|||" + body);
                    } else {
                        cmds.add("__MALFORMED_TOOL__:write " + fname);
                    }
                } else if (lowCmd.startsWith("patch ")) {
                    String fname = cmd.substring(6).trim().split("\\s+")[0];
                    StringBuilder searchBuf = new StringBuilder();
                    StringBuilder replaceBuf = new StringBuilder();
                    boolean hasEndAhead = false;
                    for (int scan = i + 1; scan < lines.length; scan++) {
                        String st = stripLinePrefix(lines[scan]);
                        if (st.equals("<<<END>>>")) {
                            hasEndAhead = true;
                            break;
                        }
                        if (st.startsWith("[[RUN]]") || st.startsWith("TOOL_CALL:")) {
                            break;
                        }
                    }
                    int mode = 0;
                    boolean hitEnd = false;
                    int j = i + 1;
                    for (; j < lines.length; j++) {
                        String ln = lines[j];
                        String lnt = ln.trim();
                        String lnp = stripLinePrefix(ln);
                        if (lnt.equals("<<<END>>>")) {
                            hitEnd = true;
                            break;
                        }
                        if (!hasEndAhead && mode == 2 && replaceBuf.length() > 0 && (lnp.startsWith("TOOL_CALL:") || lnp.startsWith("[[RUN]]"))) break;
                        if (lnt.equals("<<<SEARCH>>>")) { mode = 1; continue; }
                        if (lnt.equals("<<<REPLACE>>>")) { mode = 2; continue; }
                        if (mode == 1) {
                            if (searchBuf.length() > 0) searchBuf.append("\n");
                            searchBuf.append(ln);
                        } else if (mode == 2) {
                            if (replaceBuf.length() > 0) replaceBuf.append("\n");
                            replaceBuf.append(ln);
                        }
                    }
                    i = hitEnd ? j : Math.max(i, j - 1);
                    if (mode == 2 && searchBuf.length() > 0) {
                        cmds.add("patch " + fname + "|||" + searchBuf.toString() + "<<<REPLACE>>>" + replaceBuf.toString());
                    } else {
                        cmds.add("__MALFORMED_TOOL__:patch " + fname);
                    }
                } else {
                    cmds.add(cmd);
                }
            }
        }
        String lowReply = reply.toLowerCase(Locale.ROOT);
        if (cmds.isEmpty() && lowReply.contains("ml") && lowReply.contains("parameter")) {
            Matcher dm = Pattern.compile("<\\s*[|\uFF5C]\\s*[A-Z]{2,8}ML\\s*[|\uFF5C]\\s*parameter[^>]*>(.*?)</\\s*[|\uFF5C]\\s*[A-Z]{2,8}ML\\s*[|\uFF5C]\\s*parameter\\s*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(reply);
            while (dm.find()) {
                String dcmd = dm.group(1).trim();
                if (!dcmd.isEmpty()) cmds.add(dcmd);
            }
        }
        if (cmds.isEmpty() && lowReply.contains("<tool_call>")) {
            Matcher jtm = Pattern.compile("(?is)<tool_call>\\s*(\\{.*?\\})\\s*</tool_call>").matcher(reply);
            while (jtm.find()) {
                try {
                    JSONObject obj = new JSONObject(jtm.group(1));
                    String fn = obj.optString("name", obj.optString("tool", "")).trim();
                    JSONObject argsObj = obj.optJSONObject("arguments");
                    if (argsObj == null) argsObj = obj.optJSONObject("args");
                    if (!fn.isEmpty()) {
                        StringBuilder sb = new StringBuilder(fn);
                        if (argsObj != null) {
                            String[] prefKeys = {"command", "cmd", "path", "file", "query", "url", "pattern"};
                            boolean usedPref = false;
                            for (String pk : prefKeys) {
                                if (argsObj.has(pk)) {
                                    String v = argsObj.optString(pk, "").trim();
                                    if (!v.isEmpty()) { sb.append(" ").append(v); usedPref = true; }
                                }
                            }
                            if (argsObj.has("range")) {
                                String rg = argsObj.optString("range", "").trim();
                                if (!rg.isEmpty()) { sb.append(" ").append(rg); usedPref = true; }
                            } else if (argsObj.has("start") && argsObj.has("end")) {
                                String startStr = argsObj.optString("start", "").trim();
                                String endStr = argsObj.optString("end", "").trim();
                                if (!startStr.isEmpty() && !endStr.isEmpty()) {
                                    sb.append(" ").append(startStr).append("-").append(endStr);
                                    usedPref = true;
                                }
                            }
                            if (!usedPref) {
                                JSONArray ks = argsObj.names();
                                if (ks != null) {
                                    for (int ki = 0; ki < ks.length(); ki++) {
                                        String v = argsObj.optString(ks.optString(ki), "").trim();
                                        if (!v.isEmpty()) sb.append(" ").append(v);
                                    }
                                }
                            }
                        } else if (obj.has("command")) {
                            String v = obj.optString("command", "").trim();
                            if (!v.isEmpty()) sb.append(" ").append(v);
                        }
                        cmds.add(sb.toString().trim());
                    }
                } catch (Throwable ignored) {}
            }
        }
        if (cmds.isEmpty() && (lowReply.contains("<tool_call>") || lowReply.contains("<function="))) {
            Matcher fm = AgentBrain.XML_FUNC_PAT.matcher(reply);
            if (fm.find()) {
                String fn = fm.group(1).trim();
                Matcher pm = AgentBrain.XML_PARAM_PAT.matcher(reply);
                StringBuilder args = new StringBuilder();
                while (pm.find()) {
                    String val = pm.group(1).trim();
                    if (!val.isEmpty()) {
                        if (args.length() > 0) args.append(" ");
                        args.append(val);
                    }
                }
                String combined = (fn + " " + args.toString()).trim();
                if (!combined.isEmpty()) cmds.add(combined);
            }
        }
        return cmds;
    }

    static String sanitizeReply(String reply) {
        if (reply == null) return "";
        String s = reply.replaceAll("(?is)<think>.*?</think>", "")
            .replaceAll("\\[[^\\]]*\\]\\(sandbox:/[^)]+\\)", "")
            .replaceAll("sandbox:/mnt/data/\\S+", "")
            .trim();
        s = s.replaceAll("(?is)<\\s*[|\\uFF5C]\\s*[A-Z]{2,8}ML\\s*[|\\uFF5C]\\s*calls\\s*>.*?</\\s*[|\\uFF5C]\\s*[A-Z]{2,8}ML\\s*[|\\uFF5C]\\s*calls\\s*>", "").trim();
        s = s.replaceAll("(?is)<\\s*[|\\uFF5C]\\s*[A-Z]{2,8}ML\\s*[|\\uFF5C]\\s*invoke[^>]*>.*?</\\s*[|\\uFF5C]\\s*[A-Z]{2,8}ML\\s*[|\\uFF5C]\\s*invoke\\s*>", "").trim();
        s = s.replaceAll("(?is)</?\\s*[|\\uFF5C]\\s*[A-Z]{2,8}ML\\s*[|\\uFF5C][^>]*>", "").trim();
        s = s.replaceAll("(?is)<tool_call>.*?</tool_call>", "").trim();
        s = s.replaceAll("(?is)<function=.*?</function>", "").trim();
        s = s.replaceAll("(?is)\\[\\[RUN\\]\\][\\s\\S]*?\\[\\[/RUN\\]\\]", "").trim();
        s = s.replaceAll("(?m)^TOOL_CALL:.*$", "");
        s = s.replaceAll("(?m)^\\[\\[/?RUN\\]\\].*$", "");
        s = s.replaceAll("(?m)^(?:web_search|image_search|gh_pull|gh_push|port_check|check_code)\\s+.*$", "");
        s = s.replace("<<<END>>>", "").replace("[[/RUN]]", "").replace("[[RUN]]", "");
        s = s.replaceAll("\\n{3,}", "\n\n").trim();
        return s;
    }

    static String formatCompactStep(String cmd) {
        if (cmd == null) return "";
        String low = cmd.toLowerCase(Locale.ROOT);
        if (low.startsWith("termux_run ")) return "[TERMUX] " + cmd.substring(11).trim();
        if (low.startsWith("termux_")) return "[TERMUX] " + cmd.trim();
        if (low.startsWith("write ")) {
            int sep = cmd.indexOf("|||");
            String fn = sep > 6 ? cmd.substring(6, sep).trim() : cmd.substring(6).trim().split("\\s+")[0];
            return "[SANDBOX] menulis " + fn.replace("\"", "");
        }
        if (low.startsWith("patch ")) {
            int sep = cmd.indexOf("|||");
            String fn = sep > 6 ? cmd.substring(6, sep).trim() : cmd.substring(6).trim().split("\\s+")[0];
            return "[SANDBOX] patch " + fn.replace("\"", "");
        }
        if (low.startsWith("check_code ")) return "[SANDBOX] uji kode " + cmd.substring(11).trim();
        if (low.startsWith("zip ")) return "[SANDBOX] membungkus " + cmd.substring(4).trim().split("\\s+")[0];
        if (low.startsWith("gh_pull ")) return "pull GitHub";
        if (low.startsWith("gh_push ")) return "push GitHub";
        if (low.startsWith("port_check ")) return "cek port " + cmd.substring(11).trim();
        if (low.startsWith("unzip ")) return "[SANDBOX] mengekstrak " + cmd.substring(6).trim().replace("\"", "");
        if (low.startsWith("download ")) return "mengunduh file";
        if (low.startsWith("web_search ")) return "cari web: " + cmd.substring(11).trim();
        if (low.startsWith("image_search ")) return "cari gambar: " + cmd.substring(13).trim();
        if (low.startsWith("fetch ")) return "membuka tautan";
        if (low.startsWith("read ")) return "baca " + clipStepArg(cmd.substring(5).trim().replace("\"", ""));
        if (low.startsWith("review ")) return "review " + clipStepArg(cmd.substring(7).trim().replace("\"", ""));
        if (low.startsWith("grep ")) return "grep " + clipStepArg(cmd.substring(5).trim());
        if (low.startsWith("find ")) return "find " + clipStepArg(cmd.substring(5).trim());
        if (low.equals("ls") || low.startsWith("ls ")) return clipStepArg(cmd.trim());
        if (low.startsWith("cat ") || low.startsWith("diff ")) return "[SANDBOX] " + cmd.trim();
        if (low.startsWith("deep_")) return "[SANDBOX] " + cmd.trim();
        if (low.startsWith("app_open ")) return "membuka " + cmd.substring(9).trim();
        if (low.startsWith("ui_tree")) return "membaca layar";
        if (low.startsWith("ui_click ")) return "klik " + cmd.substring(9).trim();
        if (low.startsWith("ui_click_idx ")) return "klik #" + cmd.substring(13).trim();
        if (low.startsWith("ui_click_id ")) return "klik id " + cmd.substring(12).trim();
        if (low.startsWith("ui_double_tap ")) return "ketuk ganda " + cmd.substring(14).trim();
        if (low.startsWith("ui_tap ")) return "sentuh " + cmd.substring(7).trim();
        if (low.startsWith("gh_search ")) return "cari GitHub: " + cmd.substring(10).trim();
        if (low.startsWith("hf_search ")) return "cari HuggingFace: " + cmd.substring(10).trim();
        if (low.equals("ui_paste")) return "tempel clipboard";
        if (low.startsWith("ui_drag ")) return "geser slider";
        if (low.startsWith("ui_ask_human")) return "menunggu bantuan pengguna";
        if (low.startsWith("vol_set ")) return "atur volume";
        if (low.startsWith("ringer_mode ")) return "mode suara";
        if (low.startsWith("dnd_")) return "atur DND";
        if (low.startsWith("brightness_set ")) return "atur kecerahan";
        if (low.equals("device_status")) return "cek status HP";
        if (low.startsWith("outline ")) return "[SANDBOX] petakan " + cmd.substring(8).trim();
        if (low.startsWith("notif_list")) return "baca notifikasi";
        if (low.startsWith("yt_transcript")) return "ambil transkrip YouTube";
        if (low.startsWith("ui_read_page")) return "baca & rangkum halaman";
        if (low.startsWith("web_read")) return "baca artikel web";
        if (low.startsWith("web_screenshot")) return "ambil screenshot web";
        if (low.startsWith("sub_agents")) return "[SANDBOX] jalankan sub-agent paralel";
        if (low.startsWith("inspect_zip")) return "[SANDBOX] periksa isi arsip ZIP";
        if (low.startsWith("skill_install")) return "pasang skill baru";
        if (low.startsWith("schedule_add")) return "jadwalkan pengingat";
        if (low.equals("root_diag")) return "diagnosa root aman";
        if (low.equals("root_revive_a11y")) return "pulihkan aksesibilitas";
        if (low.startsWith("notif_reply ")) return "balas notifikasi";
        if (low.startsWith("ui_wait_for ")) return "menunggu " + cmd.substring(12).trim();
        if (low.startsWith("ui_scroll_to ")) return "scroll cari " + cmd.substring(13).trim();
        if (low.startsWith("alarm_set ")) return "pasang alarm";
        if (low.startsWith("timer_set ")) return "pasang timer";
        if (low.startsWith("maps_nav ")) return "buka Maps";
        if (low.startsWith("settings_open ")) return "buka pengaturan";
        if (low.startsWith("ui_type_send ")) return "ketik & kirim";
        if (low.equals("take_screenshot")) return "ambil screenshot";
        if (low.equals("battery_unrestrict")) return "buka anti-kill baterai";
        if (low.startsWith("ui_type_idx")) return "mengetik di kolom";
        if (low.startsWith("ui_type")) return "mengetik teks";
        if (low.startsWith("ui_scroll ")) return "scroll " + cmd.substring(10).trim();
        if (low.startsWith("ui_swipe ")) return "geser " + cmd.substring(9).trim();
        if (low.equals("ui_hide_keyboard")) return "tutup keyboard";
        if (low.equals("ui_vision")) return "lihat layar (Vision SoM)";
        if (low.equals("lock_screen")) return "kunci layar";
        if (low.startsWith("torch ")) return "senter " + cmd.substring(6).trim();
        if (low.startsWith("vibrate")) return "getar";
        if (low.equals("battery_status")) return "cek baterai";
        if (low.equals("clipboard_get")) return "baca clipboard";
        if (low.startsWith("open_url ")) return "membuka tautan";
        if (low.startsWith("media_ctrl ")) return "media " + cmd.substring(11).trim();
        if (low.startsWith("sh ")) return "[SANDBOX] sh " + cmd.substring(3).trim();
        return cmd;
    }

}
