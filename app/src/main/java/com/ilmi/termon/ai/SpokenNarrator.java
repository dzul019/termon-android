package com.ilmi.termon.ai;

import android.content.Context;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

public class SpokenNarrator {

    public static class Segment {
        public final String text;
        public final int pauseAfterMs;
        public final float rateMul;
        public final float pitchMul;

        public Segment(String text, int pauseAfterMs) {
            this(text, pauseAfterMs, 1.0f, 1.00f);
        }

        public Segment(String text, int pauseAfterMs, float rateMul, float pitchMul) {
            this.text = text;
            this.pauseAfterMs = pauseAfterMs;
            this.rateMul = rateMul;
            this.pitchMul = pitchMul;
        }
    }

    private static final String[][] VOICE_VISION_SLANG = {
        {"tes", "tess"}, {"test", "tess"}, {"vn", "pesan suara"}, {"wa", "watsap"},
        {"dc", "discord"}, {"vc", "voice chat"}, {"dm", "pesan pribadi"}, {"yt", "yutub"},
        {"ig", "instagram"}, {"tt", "tiktok"}, {"fb", "fesbuk"}, {"hp", "hape"},
        {"pc", "komputer"}, {"ai", "ei ai"}, {"api", "e pi ai"}, {"cpu", "si pi yu"},
        {"gpu", "ji pi yu"}, {"pdf", "pe de ef"}, {"wifi", "waifai"}, {"update", "apdet"},
        {"download", "donlot"}, {"upload", "aplot"}, {"restart", "ristart"}, {"reply", "riplai"},
        {"chat", "cet"}, {"owner", "oner"}, {"error", "eror"}, {"yg", "yang"},
        {"gw", "gue"}, {"gua", "gue"}, {"gwe", "gue"}, {"lu", "elu"}, {"lo", "elu"},
        {"loe", "elu"}, {"aq", "aku"}, {"ak", "aku"}, {"km", "kamu"}, {"kmu", "kamu"},
        {"gk", "nggak"}, {"ga", "nggak"}, {"gak", "nggak"}, {"ngga", "nggak"},
        {"dg", "dengan"}, {"dgn", "dengan"}, {"tp", "tapi"}, {"tpi", "tapi"},
        {"utk", "untuk"}, {"untk", "untuk"}, {"krn", "karena"}, {"karna", "karena"},
        {"jd", "jadi"}, {"jdi", "jadi"}, {"sm", "sama"}, {"sma", "sama"},
        {"dlm", "dalam"}, {"blm", "belum"}, {"blom", "belum"}, {"sdh", "udah"},
        {"udh", "udah"}, {"org", "orang"}, {"orng", "orang"}, {"bgt", "banget"},
        {"bgtt", "banget"}, {"bkn", "bukan"}, {"kl", "kalau"}, {"klo", "kalau"},
        {"kalo", "kalau"}, {"bs", "bisa"}, {"bsa", "bisa"}, {"jg", "juga"},
        {"jga", "juga"}, {"aj", "aja"}, {"ajh", "aja"}, {"sbg", "sebagai"},
        {"tsb", "tersebut"}, {"dll", "dan lain lain"}, {"dsb", "dan sebagainya"},
        {"dst", "dan seterusnya"}, {"dkk", "dan kawan kawan"}, {"skrg", "sekarang"},
        {"skg", "sekarang"}, {"bntr", "bentar"}, {"bntar", "bentar"}, {"tgg", "tunggu"},
        {"gmn", "gimana"}, {"knp", "kenapa"}, {"knpa", "kenapa"}, {"dmn", "di mana"},
        {"kpn", "kapan"}, {"emg", "emang"}, {"emng", "emang"}, {"msh", "masih"},
        {"dr", "dari"}, {"dri", "dari"}, {"pd", "pada"}, {"pda", "pada"},
        {"sy", "saya"}, {"sya", "saya"}, {"td", "tadi"}, {"tdi", "tadi"},
        {"bsk", "besok"}, {"kmrn", "kemarin"}, {"lg", "lagi"}, {"lgi", "lagi"},
        {"pke", "pakai"}, {"pake", "pakai"}, {"bnyk", "banyak"}, {"byk", "banyak"},
        {"dkt", "dekat"}, {"mkn", "makan"}, {"tdr", "tidur"}, {"plg", "pulang"},
        {"jln", "jalan"}, {"bgtu", "begitu"}, {"gtu", "gitu"}, {"gt", "gitu"},
        {"gpp", "nggak apa apa"}, {"gapapa", "nggak apa apa"}, {"otw", "lagi di jalan"},
        {"btw", "ngomong ngomong"}, {"fyi", "sekadar info"}, {"asap", "secepatnya"},
        {"thx", "makasih"}, {"tq", "makasih"}, {"makasi", "makasih"},
        {"ndak", "indak"}, {"ndk", "indak"}, {"dak", "indak"}, {"baa", "ba a"},
        {"jaan", "ja an"}, {"waang", "wa ang"}, {"ciek", "ci ek"}, {"duo", "du o"},
        {"juo", "ju o"}, {"maota", "ma ota"}, {"dima", "di ma"}, {"dunsanak", "dun sanak"},
        {"onde", "ondeh"}, {"mande", "mandeh"}, {"den", "denai"}
    };

    public static String polishIndonesianPronunciation(String rawText) {
        if (rawText == null || rawText.isEmpty()) return "";
        String s = rawText;
        s = s.replaceAll("([a-z0-9])([.,!?])([A-Za-z])", "$1$2 $3");
        s = s.replaceAll("->|=>|→", " jadi ");
        s = s.replaceAll("\\s*&\\s*", " dan ");
        s = s.replaceAll("\\s*\\+\\s*", " plus ");
        s = s.replaceAll("(?<=[a-zA-Z])/(?=[a-zA-Z])", " atau ");
        s = s.replaceAll("(?i)ba['’]a", "ba a");
        s = s.replaceAll("(?i)ma['’]af", "maaf");
        s = s.replaceAll("(?i)jum['’]at", "jumat");
        s = s.replaceAll("['’]", "");
        s = s.replaceAll("(?i)\\bwkwk+\\w*", "hehe");
        s = s.replaceAll("(?i)\\bv(\\d+)\\.(\\d+)", "versi $1 titik $2");
        s = s.replaceAll("(?i)\\bv(\\d+)\\b", "versi $1");
        s = s.replaceAll("(\\d+)\\s*°\\s*[cC]", "$1 derajat celsius");
        s = s.replaceAll("(\\d+)\\s*%", "$1 persen");
        s = s.replaceAll("(?i)(\\d+)\\s*gb\\b", "$1 gigabait");
        s = s.replaceAll("(?i)(\\d+)\\s*mb\\b", "$1 megabait");
        s = s.replaceAll("(?i)(\\d+)\\s*hz\\b", "$1 hertz");
        s = s.replaceAll("(?i)(\\d+)\\s*fps\\b", "$1 ef pe es");
        for (String[] pair : VOICE_VISION_SLANG) {
            s = s.replaceAll("(?i)\\b" + pair[0] + "\\b", pair[1]);
        }
        return s.replaceAll("\\s+", " ").trim();
    }

    private static volatile JSONObject cachedDict = null;

    private static JSONObject loadDict(Context ctx) {
        if (cachedDict != null) return cachedDict;
        if (ctx == null) return new JSONObject();
        try (InputStream in = ctx.getApplicationContext().getAssets().open("speech_dict.json");
             java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int r;
            while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
            cachedDict = new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
            return cachedDict;
        } catch (Throwable ignored) {
            return new JSONObject();
        }
    }

    public static List<Segment> buildSegments(Context ctx, String rawMarkdown, boolean naturalPauses) {
        List<Segment> out = new ArrayList<>();
        if (rawMarkdown == null || rawMarkdown.trim().isEmpty()) return out;

        JSONObject dict = loadDict(ctx);
        JSONObject init = dict.optJSONObject("initiatives");
        String narrated = narrateCodeBlocks(dict, rawMarkdown);
        narrated = narrated.replaceAll("\\[([^\\]]+)\\]\\((https?://[^)]+)\\)", "$1");
        narrated = narrated.replaceAll("https?://\\S+", "tautan terkait");
        narrated = narrated.replace("->", ", lalu ");
        narrated = narrated.replace("=>", " menjadi ");
        narrated = narrated.replace("·", ", ");
        narrated = narrated.replace("&amp;", " dan ");

        String lowAll = rawMarkdown.toLowerCase(Locale.US);
        boolean isErrorReply = (lowAll.contains("error") || lowAll.contains("gagal")
            || lowAll.contains("exception") || lowAll.contains("penyebab") || lowAll.contains("masalah"))
            && !lowAll.startsWith("halo") && !lowAll.startsWith("oke");

        if (isErrorReply && rawMarkdown.length() > 90 && init != null) {
            String errIntro = init.optString("error_intro", "");
            if (!errIntro.isEmpty()) {
                out.add(new Segment(errIntro, naturalPauses ? 180 : 0));
            }
        }

        List<String> ordinals = readStringArray(dict, "ordinals");
        String[] lines = narrated.split("\\r?\\n");
        int bulletIdx = 0;
        int totalBullets = 0;

        for (String rawLine : lines) {
            String t = rawLine.trim();
            if (t.isEmpty()) {
                bulletIdx = 0;
                continue;
            }
            if (t.startsWith("|") && t.endsWith("|")) continue;
            if (t.matches("^[-_=]{3,}$")) continue;

            boolean isBullet = t.startsWith("- ") || t.startsWith("* ") || t.startsWith("• ");
            boolean isNum = t.matches("^\\d+[.)]\\s+.*");
            String spokenLine;
            if (isBullet || isNum) {
                String body = isBullet ? t.substring(2).trim() : t.replaceFirst("^\\d+[.)]\\s+", "").trim();
                String lead = bulletIdx < ordinals.size() ? ordinals.get(bulletIdx) : "Selanjutnya";
                bulletIdx++;
                totalBullets++;
                spokenLine = lead + ", " + normalizeInlineTech(dict, body);
            } else {
                bulletIdx = 0;
                spokenLine = normalizeInlineTech(dict, t);
            }

            spokenLine = spokenLine.replaceAll("[#*_`>~•|]", " ").replaceAll("\\s+", " ").trim();
            if (spokenLine.isEmpty()) continue;

            String[] clauses = naturalPauses
                ? spokenLine.split("(?<=[.!?])\\s+")
                : new String[]{spokenLine};

            for (int i = 0; i < clauses.length; i++) {
                String c = clauses[i].trim();
                if (c.isEmpty()) continue;
                boolean lastInLine = (i == clauses.length - 1);
                int pause = 0;
                if (naturalPauses) {
                    if (lastInLine) {
                        pause = (isBullet || isNum) ? 220 : 170;
                    } else {
                        pause = 140;
                    }
                }
                addChunked(out, c, pause);
            }
        }

        if (totalBullets >= 2 && init != null) {
            String stepsOutro = init.optString("steps_outro", "");
            if (!stepsOutro.isEmpty()) {
                out.add(new Segment(stepsOutro, 0));
            }
        }
        return mergeForFluidSpeech(out);
    }

    private static List<Segment> mergeForFluidSpeech(List<Segment> raw) {
        List<Segment> merged = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return merged;
        StringBuilder buf = new StringBuilder();
        for (Segment seg : raw) {
            if (seg == null || seg.text == null || seg.text.trim().isEmpty()) continue;
            String t = seg.text.trim();
            if (buf.length() == 0) {
                buf.append(t);
            } else if (buf.length() + t.length() + 2 <= 170) {
                char last = buf.charAt(buf.length() - 1);
                if (last != '.' && last != '!' && last != '?' && last != ',') buf.append(".");
                buf.append(" ").append(t);
            } else {
                merged.add(new Segment(buf.toString(), 0));
                buf.setLength(0);
                buf.append(t);
            }
        }
        if (buf.length() > 0) {
            merged.add(new Segment(buf.toString(), 0));
        }
        List<Segment> prosodyOut = new ArrayList<>();
        for (int i = 0; i < merged.size(); i++) {
            String t = merged.get(i).text;
            boolean isQ = t.endsWith("?");
            boolean isEx = t.endsWith("!");
            float pitchMul = isQ ? 1.02f : (isEx ? 1.01f : (i % 2 == 0 ? 1.00f : 0.99f));
            float rateMul = isQ ? 0.98f : (isEx ? 1.03f : (i == 0 ? 1.01f : 1.00f));
            int pause = (i == merged.size() - 1) ? 0 : 200;
            prosodyOut.add(new Segment(t, pause, rateMul, pitchMul));
        }
        return prosodyOut;
    }

    private static void addChunked(List<Segment> out, String text, int pauseAfterMs) {
        if (text.length() <= 165) {
            out.add(new Segment(text, pauseAfterMs));
            return;
        }
        String[] parts = text.split("(?<=[,;:])\\s+");
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i].trim();
            if (p.isEmpty()) continue;
            if (cur.length() + p.length() + 1 > 165 && cur.length() > 0) {
                out.add(new Segment(cur.toString().trim(), 110));
                cur.setLength(0);
            }
            if (cur.length() > 0) cur.append(" ");
            cur.append(p);
        }
        if (cur.length() > 0) {
            out.add(new Segment(cur.toString().trim(), pauseAfterMs));
        }
    }

    private static String narrateCodeBlocks(JSONObject dict, String input) {
        Pattern p = Pattern.compile("```([a-zA-Z0-9_+-]*)\\s*([\\s\\S]*?)```");
        Matcher m = p.matcher(input);
        StringBuffer sb = new StringBuffer();
        boolean mentionedNonShellCode = false;
        JSONObject init = dict.optJSONObject("initiatives");
        String codeNote = init != null
            ? init.optString("code_note", "Kodenya sudah saya tulis di layar, tinggal kamu salin.")
            : "Kodenya sudah saya tulis di layar, tinggal kamu salin.";
        String termIntro = init != null
            ? init.optString("terminal_intro", "Untuk perintah terminalnya:")
            : "Untuk perintah terminalnya:";

        while (m.find()) {
            String lang = m.group(1) != null ? m.group(1).trim().toLowerCase(Locale.US) : "";
            String code = m.group(2) != null ? m.group(2).trim() : "";
            boolean isShell = lang.equals("bash") || lang.equals("sh") || lang.equals("shell")
                || lang.equals("zsh") || lang.equals("termux")
                || (lang.isEmpty() && looksLikeShell(code));

            String replacement;
            if (isShell) {
                replacement = dictateTerminalBlock(dict, termIntro, code);
            } else if (!mentionedNonShellCode) {
                mentionedNonShellCode = true;
                replacement = codeNote;
            } else {
                replacement = "";
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement.isEmpty() ? "\n" : "\n" + replacement + "\n"));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static boolean looksLikeShell(String code) {
        String low = code.toLowerCase(Locale.US);
        return low.contains("cd ") || Pattern.compile("(?m)(?:^|[\\s;&|])ls(?:$|[\\s-])").matcher(low).find()
            || low.contains("rm ") || low.contains("git ") || low.contains("unzip ") || low.contains("gh run")
            || low.contains("pkg ") || low.contains("apt ") || low.contains("mkdir ");
    }

    private static String dictateTerminalBlock(JSONObject dict, String intro, String code) {
        JSONArray rules = dict.optJSONArray("bash");
        Set<String> actions = new LinkedHashSet<>();
        if (rules != null) {
            String[] tokens = code.split("[\\r\\n;&|]+");
            for (String tk : tokens) {
                String low = tk.trim().toLowerCase(Locale.US);
                if (low.isEmpty()) continue;
                for (int i = 0; i < rules.length(); i++) {
                    JSONObject rule = rules.optJSONObject(i);
                    if (rule == null) continue;
                    String match = rule.optString("match", "").toLowerCase(Locale.US);
                    String say = rule.optString("say", "");
                    String trimmedMatch = match.trim();
                    if (!trimmedMatch.isEmpty() && !say.isEmpty()
                        && Pattern.compile("(?:^|\\s)" + Pattern.quote(trimmedMatch) + "(?:$|\\s)").matcher(low).find()) {
                        actions.add(say);
                        break;
                    }
                }
                if (actions.size() >= 4) break;
            }
        }
        if (actions.isEmpty()) {
            return "Perintah terminalnya sudah saya tulis di layar, tinggal kamu jalankan.";
        }
        List<String> list = new ArrayList<>(actions);
        StringBuilder sb = new StringBuilder(intro).append(" ");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) {
                sb.append(i == list.size() - 1 ? ", lalu " : ", ");
            }
            sb.append(list.get(i));
        }
        sb.append(".");
        return sb.toString();
    }

    private static String normalizeInlineTech(JSONObject dict, String s) {
        String r = s;
        JSONArray bashRules = dict.optJSONArray("bash");
        if (bashRules != null) {
            for (int i = 0; i < bashRules.length(); i++) {
                JSONObject rule = bashRules.optJSONObject(i);
                if (rule == null) continue;
                String match = rule.optString("match", "").trim();
                String say = rule.optString("say", "");
                if (match.length() >= 2 && !say.isEmpty()) {
                    r = r.replace("`" + match + "`", say);
                }
            }
        }
        r = r.replaceAll("`([^`]+)`", "$1");
        r = r.replaceAll("(?i)\\bdzul\\b", "de zul");
        r = r.replaceAll("!\\s+(?=[A-Za-z])", ", ");
        JSONObject abbrs = dict.optJSONObject("abbreviations");
        if (abbrs != null) {
            Iterator<String> keys = abbrs.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                String v = abbrs.optString(k, "");
                if (!v.isEmpty()) {
                    r = r.replaceAll("\\b" + Pattern.quote(k) + "\\b", java.util.regex.Matcher.quoteReplacement(v));
                }
            }
        }
        r = r.replaceAll("Rp\\s*([0-9.,]+)", "$1 rupiah");
        return polishIndonesianPronunciation(r);
    }

    private static List<String> readStringArray(JSONObject obj, String key) {
        List<String> out = new ArrayList<>();
        JSONArray arr = obj != null ? obj.optJSONArray(key) : null;
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                out.add(arr.optString(i, ""));
            }
        }
        return out;
    }
}
