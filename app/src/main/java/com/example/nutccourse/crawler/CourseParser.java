package com.example.nutccourse.crawler;

import org.json.JSONArray;
import org.json.JSONException;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.Elements;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 學校網頁 → 原始欄位。只負責「哪一格是什麼」，不做型別轉換
 * （轉換在 CourseCleaner），網站改版時只需要改這一層。
 * 規則與原 Python 專案 backend/crawler/parser.py 相同。
 */
public final class CourseParser {
    private CourseParser() {
    }

    private static final Pattern CCID = Pattern.compile("course_detail\\((\\d+)\\)");

    /** 學期下拉選單的一個選項，例如 1151 / 115(上)。 */
    public static class SemesterOption {
        public final String value;
        public final String label;

        public SemesterOption(String value, String label) {
            this.value = value;
            this.label = label;
        }
    }

    /**
     * 從 /public/clsno_list.js 取出某學期的班級清單 [[班級代碼, 班級名稱], ...]。
     * 日間部的 key 是 g_Clsno['D1_1151']。找不到該學期時丟出 IllegalArgumentException。
     */
    public static List<String[]> parseClsnoJs(String jsText, String sem, String prefix) {
        String key = "g_Clsno['" + prefix + "_" + sem + "']";
        int start = jsText.indexOf(key);
        if (start < 0) throw new IllegalArgumentException("學校資料裡找不到 " + sem + " 學期的班級清單");
        Matcher m = Pattern.compile("=\\s*(\\[.*?\\])\\s*;", Pattern.DOTALL).matcher(jsText.substring(start));
        if (!m.find()) throw new IllegalArgumentException("無法解析 " + sem + " 學期的班級清單");
        List<String[]> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(m.group(1));
            for (int i = 0; i < arr.length(); i++) {
                JSONArray pair = arr.getJSONArray(i);
                out.add(new String[]{String.valueOf(pair.get(0)), String.valueOf(pair.get(1))});
            }
        } catch (JSONException e) {
            throw new IllegalArgumentException("無法解析 " + sem + " 學期的班級清單：" + e.getMessage());
        }
        return out;
    }

    /** 課程查詢頁上 <select id="sem"> 的選項。學校每學期會加一個新選項。 */
    public static List<SemesterOption> parseSemesterOptions(String html) {
        Document doc = Jsoup.parse(html);
        Element select = doc.selectFirst("select#sem");
        if (select == null) select = doc.selectFirst("select[name=sem]");
        List<SemesterOption> out = new ArrayList<>();
        if (select == null) return out;
        for (Element opt : select.select("option")) {
            String v = CourseCleaner.strip(opt.attr("value"));
            if (!v.isEmpty()) out.add(new SemesterOption(v, CourseCleaner.strip(opt.text())));
        }
        return out;
    }

    /** 每頁 20 筆；分頁區 <div class="page"> 裡有「下一頁」連結就還有下一頁。 */
    public static boolean hasNextPage(Document doc) {
        Element page = doc.selectFirst("div.page");
        if (page == null) return false;
        for (Element a : page.select("a")) {
            if (a.text().contains("下一頁")) return true;
        }
        return false;
    }

    public static Document parse(String html) {
        Document doc = Jsoup.parse(html);
        // 不要自動排版，讓 subject 欄位的 HTML 保持原樣給 CourseCleaner 用
        doc.outputSettings().prettyPrint(false);
        return doc;
    }

    /** 解析一頁課程表格（table.grid_view），沒有表格時回傳空清單。 */
    public static List<RawRow> parseCourseList(Document doc) {
        List<RawRow> rows = new ArrayList<>();
        Element table = doc.selectFirst("table.grid_view");
        if (table == null) return rows;
        Elements trs = table.select("tr");
        for (int i = 1; i < trs.size(); i++) {
            Elements tds = trs.get(i).select("td");
            if (tds.size() < 13) continue;

            RawRow r = new RawRow();
            Element action = tds.get(12).selectFirst("a");
            if (action != null && action.hasAttr("onclick")) {
                Matcher m = CCID.matcher(action.attr("onclick"));
                if (m.find()) r.ccid = Integer.parseInt(m.group(1));
            }
            r.courseId = text(tds.get(1));
            r.className = text(tds.get(2));
            r.subjectHtml = tds.get(3).html();
            r.group = text(tds.get(4));
            r.timeRaw = text(tds.get(5));
            r.typeRaw = text(tds.get(6));
            r.hoursCreditsRaw = text(tds.get(7));
            r.studentsRaw = text(tds.get(8));
            r.teacher = text(tds.get(9));
            r.capacityRaw = text(tds.get(10));
            r.openForOtherRaw = text(tds.get(11));
            rows.add(r);
        }
        return rows;
    }

    /**
     * 比照 BeautifulSoup 的 get_text(strip=True)：每一段文字各自去頭尾空白後直接相接。
     * （Jsoup 的 text() 會在段落間補空白，結果不同。）
     */
    static String text(Element el) {
        StringBuilder sb = new StringBuilder();
        appendText(el, sb);
        return sb.toString();
    }

    private static void appendText(Node node, StringBuilder sb) {
        for (Node child : node.childNodes()) {
            if (child instanceof TextNode) {
                String t = CourseCleaner.strip(((TextNode) child).getWholeText());
                if (!t.isEmpty()) sb.append(t);
            } else {
                appendText(child, sb);
            }
        }
    }
}
