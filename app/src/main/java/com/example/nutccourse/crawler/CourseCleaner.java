package com.example.nutccourse.crawler;

import com.example.nutccourse.data.Course;
import com.example.nutccourse.data.Session;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把爬蟲抓到的原始欄位整理成 Course。
 * 規則與原 Python 專案 backend/crawler/cleaner.py 相同：
 *  - 上課時間「星期二第５～７節 (2703)」→ 星期、節次、教室，支援多時段
 *  - 課名裡的學年、併班、備註、全英語、通識領域、體育項目標記
 *  - 由班級名稱判斷學制與年級
 */
public final class CourseCleaner {
    private CourseCleaner() {
    }

    // ---------- 學制／年級 ----------

    private static final String GRADE_CHARS = "一二三四五六";
    private static final Pattern PAT_5PROF = Pattern.compile("[一二三四五六]([甲乙丙丁戊己庚辛壬癸])$");
    private static final Pattern PAT_2TECH = Pattern.compile("[一二三四五六]([Ａ-Ｚ])$");
    private static final Pattern PAT_4TECH = Pattern.compile("[一二三四五六]([0-9０-９]+)$");
    private static final Pattern PAT_PHD = Pattern.compile("博([一二三四])$");
    private static final Pattern PAT_GRAD_INSERVICE = Pattern.compile("所專([一二三四])$");
    private static final Pattern PAT_GRAD = Pattern.compile("(?:所)?研([一二三四])$");
    private static final Pattern GRADE_CHAR = Pattern.compile("([一二三四五六])[^一二三四五六]*$");
    private static final Pattern DEPT = Pattern.compile("^(.+?)(所專|所研|研|博|科?菁英班|技優)?[一二三四五六七]");

    /** 回傳 {學制, 年級}；無法判斷時學制為 null、年級為 0。 */
    public static Object[] parseProgram(String className) {
        String name = className == null ? "" : className;
        if (name.startsWith("通識") || name.startsWith("體育") || name.startsWith("語言")) {
            return new Object[]{null, 0};
        }
        Matcher m = PAT_PHD.matcher(name);
        if (m.find()) return new Object[]{"博士班", grade(m.group(1))};
        m = PAT_GRAD_INSERVICE.matcher(name);
        if (m.find()) return new Object[]{"碩專班", grade(m.group(1))};
        m = PAT_GRAD.matcher(name);
        if (m.find()) return new Object[]{"碩士班", grade(m.group(1))};

        Matcher gm = GRADE_CHAR.matcher(name);
        int g = gm.find() ? grade(gm.group(1)) : 0;
        if (PAT_5PROF.matcher(name).find()) return new Object[]{"五專", g};
        if (PAT_2TECH.matcher(name).find()) return new Object[]{"二技", g};
        if (PAT_4TECH.matcher(name).find()) return new Object[]{"四技", g};
        return new Object[]{null, 0};
    }

    private static int grade(String ch) {
        int i = GRADE_CHARS.indexOf(ch);
        return i < 0 ? 0 : i + 1;
    }

    /** 「資工四甲」→「資工」、「企管所研二」→「企管」。 */
    public static String parseDept(String className) {
        if (className == null) return "";
        Matcher m = DEPT.matcher(className);
        return m.find() ? m.group(1) : className;
    }

    // ---------- 上課時間 ----------

    private static final Pattern TIME_SLOT = Pattern.compile(
            "星期([一二三四五六日天])第([^節]+)節\\s*(?:\\(([^)]*)\\))?");
    private static final String DAY_CHARS = "一二三四五六日";

    public static class TimeInfo {
        public final List<Session> sessions;
        public final boolean noSchedule;
        public final boolean parseError;

        TimeInfo(List<Session> sessions, boolean noSchedule, boolean parseError) {
            this.sessions = sessions;
            this.noSchedule = noSchedule;
            this.parseError = parseError;
        }
    }

    public static TimeInfo parseTime(String timeRaw) {
        String raw = strip(timeRaw == null ? "" : timeRaw);
        if (raw.isEmpty()) return new TimeInfo(Collections.emptyList(), true, false);

        List<String> blocks = new ArrayList<>();
        for (String b : raw.split("/")) {
            String t = strip(b);
            if (!t.isEmpty()) blocks.add(t);
        }
        List<Session> sessions = new ArrayList<>();
        for (String block : blocks) {
            Session s = parseTimeSlot(block);
            if (s != null) sessions.add(s);
        }
        boolean parseError = sessions.size() != blocks.size() || sessions.isEmpty();
        return new TimeInfo(sessions, false, parseError);
    }

    private static Session parseTimeSlot(String block) {
        Matcher m = TIME_SLOT.matcher(block);
        if (!m.find()) return null;
        String d = m.group(1);
        int day = "天".equals(d) ? 7 : DAY_CHARS.indexOf(d) + 1;
        List<Integer> periods = parsePeriods(m.group(2));
        if (day <= 0 || periods == null) return null;
        String room = m.group(3) == null ? "" : strip(m.group(3));
        return new Session(day, periods, room);
    }

    /** "５、６"→[5,6]、"５～７"→[5,6,7]、"２～４、６"→[2,3,4,6]；格式不符回傳 null。 */
    static List<Integer> parsePeriods(String rawPeriods) {
        String text = strip(normalizeDigits(rawPeriods));
        if (text.isEmpty()) return null;
        TreeSet<Integer> periods = new TreeSet<>();
        for (String part : text.split("、")) {
            part = strip(part);
            if (part.isEmpty()) continue;
            if (part.contains("～") || part.contains("~")) {
                String p = part.replace("～", "~");
                int idx = p.indexOf('~');
                String a = strip(p.substring(0, idx));
                String b = strip(p.substring(idx + 1));
                if (!isDigits(a) || !isDigits(b)) return null;
                int start = Integer.parseInt(a), end = Integer.parseInt(b);
                if (start > end) return null;
                for (int i = start; i <= end; i++) periods.add(i);
            } else if (isDigits(part)) {
                periods.add(Integer.parseInt(part));
            } else {
                return null;
            }
        }
        return periods.isEmpty() ? null : new ArrayList<>(periods);
    }

    // ---------- 課程名稱 ----------

    private static final Pattern NOTE_INFO = Pattern.compile("<span class=[\"']note_info[\"']>(.*?)</span>", Pattern.DOTALL);
    private static final Pattern EX_PROP = Pattern.compile("<span class=[\"']ex_prop[\"']>(.*?)</span>", Pattern.DOTALL);
    private static final Pattern MERGED = Pattern.compile("<em>\\((另併.*?)\\)</em>");
    private static final Pattern YEAR_LONG = Pattern.compile("<strong>\\(學年\\)</strong>");
    private static final Pattern CATEGORY_SUFFIX = Pattern.compile("\\(([^()]*領域)\\)\\s*$");
    private static final Pattern TAG = Pattern.compile("<[^>]+>");
    private static final Pattern WS = Pattern.compile("[\\s\\u00a0\\u3000]+");

    public static class Subject {
        public String name;
        public String category;
        public String peActivity;
        public boolean yearLong;
        public String mergedNote;
        public String remark;
        public boolean englishTaught;
    }

    public static Subject parseSubject(String subjectHtml) {
        Subject s = new Subject();
        String html = strip(subjectHtml == null ? "" : subjectHtml.replace("\n", " "));

        Matcher m = NOTE_INFO.matcher(html);
        if (m.find()) {
            s.remark = strip(m.group(1));
            html = NOTE_INFO.matcher(html).replaceAll("");
        }
        m = EX_PROP.matcher(html);
        if (m.find()) {
            s.englishTaught = m.group(1).contains("全英語");
            html = EX_PROP.matcher(html).replaceAll("");
        }
        m = MERGED.matcher(html);
        if (m.find()) {
            s.mergedNote = strip(m.group(1));
            html = MERGED.matcher(html).replaceAll("");
        }
        s.yearLong = YEAR_LONG.matcher(html).find();
        html = YEAR_LONG.matcher(html).replaceAll("");

        String text = TAG.matcher(html).replaceAll(" ");
        text = strip(WS.matcher(text).replaceAll(" "));

        Matcher cm = CATEGORY_SUFFIX.matcher(text);
        if (cm.find()) {
            s.category = cm.group(1);
            text = strip(text.substring(0, cm.start()));
        }
        if (s.category == null && text.contains(" - ")) {
            int idx = text.lastIndexOf(" - ");
            String base = strip(text.substring(0, idx));
            String activity = strip(text.substring(idx + 3));
            if (!base.isEmpty() && !activity.isEmpty()) {
                text = base;
                s.peActivity = activity;
            }
        }
        s.name = unescape(text);
        if (s.remark != null) s.remark = unescape(TAG.matcher(s.remark).replaceAll(""));
        return s;
    }

    // ---------- 其他欄位 ----------

    private static final Pattern HOURS_CREDITS = Pattern.compile("\\s*(\\d+)\\s*/\\s*(\\d+)");
    private static final Pattern CAPACITY = Pattern.compile("\\s*(\\d+)\\s*~\\s*(\\d+)");

    /** 原始資料一列 → Course。 */
    public static Course clean(RawRow r, String semester) {
        Course c = new Course();
        Subject subj = parseSubject(r.subjectHtml);
        TimeInfo t = parseTime(r.timeRaw);

        c.semester = semester;
        c.id = r.courseId;
        c.ccid = r.ccid;
        c.className = r.className;
        c.dept = parseDept(r.className);
        Object[] prog = parseProgram(r.className);
        c.track = (String) prog[0];
        c.grade = (Integer) prog[1];
        c.name = subj.name;
        c.category = subj.category;
        c.peActivity = subj.peActivity;
        c.yearLong = subj.yearLong;
        c.mergedNote = subj.mergedNote;
        c.remark = subj.remark;
        c.englishTaught = subj.englishTaught;
        c.group = r.group;
        c.type = r.typeRaw;
        c.teacher = r.teacher;

        Matcher hm = HOURS_CREDITS.matcher(nz(r.hoursCreditsRaw));
        if (hm.lookingAt()) {
            c.hours = Integer.parseInt(hm.group(1));
            c.credits = Integer.parseInt(hm.group(2));
        }
        Matcher capm = CAPACITY.matcher(nz(r.capacityRaw));
        if (capm.lookingAt()) {
            c.capacityMin = Integer.parseInt(capm.group(1));
            c.capacityMax = Integer.parseInt(capm.group(2));
        }
        String st = strip(nz(r.studentsRaw));
        c.students = isDigits(st) ? Integer.parseInt(st) : 0;
        c.openForOther = "是".equals(strip(nz(r.openForOtherRaw)));

        c.rawTime = r.timeRaw;
        c.sessions = Collections.unmodifiableList(t.sessions);
        c.noSchedule = t.noSchedule;
        c.parseError = t.parseError;
        return c;
    }

    // ---------- 字串工具（行為比照 Python） ----------

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    static String normalizeDigits(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (char ch : s.toCharArray()) {
            sb.append(ch >= '０' && ch <= '９' ? (char) ('0' + (ch - '０')) : ch);
        }
        return sb.toString();
    }

    static boolean isDigits(String s) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }

    private static boolean isSpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    /** 同 Python str.strip()：去掉頭尾所有 Unicode 空白（含全形空白、不換行空白）。 */
    public static String strip(String s) {
        int a = 0, b = s.length();
        while (a < b && isSpace(s.charAt(a))) a++;
        while (b > a && isSpace(s.charAt(b - 1))) b--;
        return s.substring(a, b);
    }

    /** 還原常見的 HTML 字元實體。 */
    static String unescape(String s) {
        if (s.indexOf('&') < 0) return s;
        return s.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&");
    }
}
