package com.example.nutccourse.crawler;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.example.nutccourse.data.CourseJson;
import com.example.nutccourse.data.CourseRepository;
import com.example.nutccourse.data.UserStore;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 在背景下載一個學期的課程。做成單例，畫面旋轉或離開學期頁再回來時，
 * 進度仍然看得到。一次只下載一個學期。
 */
public final class CrawlManager {

    public enum Status {IDLE, RUNNING, DONE, ERROR, CANCELLED}

    /** 目前狀態的快照（在主執行緒讀取）。 */
    public static class State {
        public Status status = Status.IDLE;
        public String semester;
        public int index;
        public int total;
        public String className;
        public int courses;
        public String message;
    }

    public interface Listener {
        void onStateChanged(State state);
    }

    private static final CrawlManager INSTANCE = new CrawlManager();

    public static CrawlManager get() {
        return INSTANCE;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final List<Listener> listeners = new ArrayList<>();
    private State state = new State();
    private NutcCrawler crawler;

    private CrawlManager() {
    }

    public State state() {
        return state;
    }

    public boolean isRunning() {
        return state.status == Status.RUNNING;
    }

    public void addListener(Listener l) {
        listeners.add(l);
        l.onStateChanged(state);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    /** 開始下載；已經有下載在跑時不做事並回傳 false。 */
    public boolean start(Context context, String sem) {
        if (isRunning()) return false;
        Context app = context.getApplicationContext();
        NutcCrawler c = new NutcCrawler();
        crawler = c;
        State s = new State();
        s.status = Status.RUNNING;
        s.semester = sem;
        s.message = "正在取得班級清單…";
        publish(s);

        executor.execute(() -> {
            try {
                NutcCrawler.Result result = c.crawlSemester(sem, (index, total, className, soFar) -> {
                    State p = new State();
                    p.status = Status.RUNNING;
                    p.semester = sem;
                    p.index = index;
                    p.total = total;
                    p.className = className;
                    p.courses = soFar;
                    p.message = "正在抓取 " + className + "（" + index + " / " + total + " 班）";
                    post(p);
                });
                if (result.courses.isEmpty()) {
                    postEnd(sem, Status.ERROR, "沒有抓到任何課程，可能學期尚未公布或網路有問題。");
                    return;
                }
                String updatedAt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.ROOT).format(new Date());
                String json = CourseJson.write(result.courses, sem, updatedAt);
                CourseRepository.saveDownloaded(app, sem, json);
                new UserStore(app).saveSemesterMeta(sem, updatedAt, result.courses.size());
                CourseRepository.invalidate();
                String msg = "完成：共 " + result.courses.size() + " 門課";
                if (result.failedClasses > 0) {
                    msg += "（有 " + result.failedClasses + " / " + result.totalClasses + " 個班級連線失敗而略過，可稍後重新下載）";
                }
                State d = new State();
                d.status = Status.DONE;
                d.semester = sem;
                d.courses = result.courses.size();
                d.total = result.totalClasses;
                d.index = result.totalClasses;
                d.message = msg;
                post(d);
            } catch (NutcCrawler.CancelledException e) {
                postEnd(sem, Status.CANCELLED, "已取消下載");
            } catch (IllegalArgumentException e) {
                postEnd(sem, Status.ERROR, e.getMessage() + "，可能尚未公布。");
            } catch (Exception e) {
                postEnd(sem, Status.ERROR, "下載失敗：" + e.getMessage() + "\n請確認手機有網路連線。");
            }
        });
        return true;
    }

    public void cancel() {
        NutcCrawler c = crawler;
        if (c != null) c.cancel();
    }

    /** 使用者看過結果後，回到閒置狀態。 */
    public void acknowledge() {
        if (!isRunning()) publish(new State());
    }

    private void postEnd(String sem, Status status, String message) {
        State s = new State();
        s.status = status;
        s.semester = sem;
        s.message = message;
        post(s);
    }

    private void post(State s) {
        main.post(() -> publish(s));
    }

    private void publish(State s) {
        state = s;
        for (Listener l : new ArrayList<>(listeners)) l.onStateChanged(s);
    }
}
