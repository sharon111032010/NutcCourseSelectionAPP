package com.example.nutccourse.crawler;

import com.example.nutccourse.data.Course;

import org.jsoup.nodes.Document;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.CookieHandler;
import java.net.CookieManager;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * 從學校公開課程查詢網站（日間部）爬取一個學期的課程。
 * 只讀取不需登入的公開頁面，每個請求之間都有延遲，避免造成學校伺服器負擔。
 *
 * 流程（與原 Python 專案 crawler.py 相同）：
 *  1. /public/clsno_list.js 取得該學期所有班級代碼
 *  2. 逐班查詢 course_list.aspx?sem=..&clsno=..，有「下一頁」就加 &_p=N 繼續
 *  3. 合併、以課程代碼去重
 *
 * 這個類別會做網路連線，必須在背景執行緒呼叫。
 */
public class NutcCrawler {
    public static final String BASE_URL = "https://aisap.nutc.edu.tw";
    private static final String LIST_PATH = "/public/day/course_list.aspx";
    private static final String CLSNO_PATH = "/public/clsno_list.js";
    private static final String DAY_PREFIX = "D1";

    /** 學校網站前有 WAF，非瀏覽器 UA 會讓連線卡住不回應，所以要偽裝成一般瀏覽器。 */
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private static final int TIMEOUT_MS = 15_000;
    private static final int MAX_RETRIES = 3;
    private static final long RETRY_BACKOFF_MS = 2_000;
    private static final long DELAY_MS = 500;

    public interface Progress {
        /** index 從 1 開始。 */
        void onClass(int index, int total, String className, int coursesSoFar);
    }

    /** 使用者按了取消。 */
    public static class CancelledException extends Exception {
        CancelledException() {
            super("已取消");
        }
    }

    public static class Result {
        public final List<Course> courses;
        public final int failedClasses;
        public final int totalClasses;

        Result(List<Course> courses, int failedClasses, int totalClasses) {
            this.courses = courses;
            this.failedClasses = failedClasses;
            this.totalClasses = totalClasses;
        }
    }

    private final Random random = new Random();
    private volatile boolean cancelled;

    public NutcCrawler() {
        // 比照 requests.Session：保留伺服器給的 cookie（例如負載平衡的 BIGipServer）
        if (CookieHandler.getDefault() == null) CookieHandler.setDefault(new CookieManager());
    }

    public void cancel() {
        cancelled = true;
    }

    public static String courseListUrl(String sem) {
        return BASE_URL + LIST_PATH + "?sem=" + sem;
    }

    /** 學期清單，取自查詢頁本身的下拉選單。 */
    public List<CourseParser.SemesterOption> fetchSemesterOptions(String anySemester)
            throws IOException, CancelledException {
        return CourseParser.parseSemesterOptions(get(courseListUrl(anySemester)));
    }

    public Result crawlSemester(String sem, Progress progress) throws IOException, CancelledException {
        List<String[]> classes = CourseParser.parseClsnoJs(get(BASE_URL + CLSNO_PATH), sem, DAY_PREFIX);
        List<Course> courses = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int failed = 0;
        for (int i = 0; i < classes.size(); i++) {
            String clsno = classes.get(i)[0];
            String className = classes.get(i)[1];
            try {
                for (RawRow row : fetchClassRows(sem, clsno)) {
                    Course c = CourseCleaner.clean(row, sem);
                    if (c.id != null && !c.id.isEmpty() && seen.add(c.id)) courses.add(c);
                }
            } catch (IOException e) {
                failed++;   // 單一班級失敗就跳過，不讓整個學期失敗
            }
            if (progress != null) progress.onClass(i + 1, classes.size(), className, courses.size());
        }
        return new Result(courses, failed, classes.size());
    }

    private List<RawRow> fetchClassRows(String sem, String clsno) throws IOException, CancelledException {
        String base = courseListUrl(sem) + "&clsno=" + clsno;
        List<RawRow> rows = new ArrayList<>();
        int page = 1;
        while (true) {
            String url = page == 1 ? base : base + "&_p=" + page;
            Document doc = CourseParser.parse(get(url));
            rows.addAll(CourseParser.parseCourseList(doc));
            if (!CourseParser.hasNextPage(doc) || page >= 50) break;
            page++;
        }
        return rows;
    }

    /** 帶重試的 GET；每次成功後都會延遲，分頁與逐班查詢都受同樣的節流。 */
    private String get(String url) throws IOException, CancelledException {
        IOException last = null;
        for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
            checkCancelled();
            try {
                String body = getOnce(url);
                sleep(DELAY_MS + (long) (random.nextDouble() * DELAY_MS * 0.4));
                return body;
            } catch (IOException e) {
                last = e;
                if (attempt < MAX_RETRIES) sleep(RETRY_BACKOFF_MS * attempt);
            }
        }
        throw new IOException("連線失敗：" + url + "（" + (last == null ? "" : last.getMessage()) + "）", last);
    }

    private String getOnce(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept-Language", "zh-TW,zh;q=0.9,en;q=0.8");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new IOException("HTTP " + code);
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            conn.disconnect();
        }
    }

    private void sleep(long ms) throws CancelledException {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            checkCancelled();
            try {
                Thread.sleep(Math.min(100, Math.max(1, end - System.currentTimeMillis())));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CancelledException();
            }
        }
    }

    private void checkCancelled() throws CancelledException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new CancelledException();
    }
}
