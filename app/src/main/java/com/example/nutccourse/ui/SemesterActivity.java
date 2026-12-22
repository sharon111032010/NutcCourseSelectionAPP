package com.example.nutccourse.ui;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.nutccourse.R;
import com.example.nutccourse.crawler.CourseParser;
import com.example.nutccourse.crawler.CrawlManager;
import com.example.nutccourse.crawler.NutcCrawler;
import com.example.nutccourse.data.CourseRepository;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 畫面 16：選擇學期。
 * 115-1 內建在 App 裡；其他學期第一次選擇時會從學校網站下載（約 5～7 分鐘），
 * 下載後存在手機上，之後可離線使用。學期清單取自學校網站的學期下拉選單。
 */
public class SemesterActivity extends BaseActivity implements CrawlManager.Listener {
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private SimpleRowAdapter adapter;
    private TextView tvHeader, tvListNote, tvProgressTitle, tvProgress;
    private View llProgress;
    private LinearProgressIndicator progress;
    private MaterialButton btnProgressAction, btnRefreshList;
    private boolean fetchingList;
    private String shownDoneFor;   // 避免同一次完成重複跳對話框

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_semester);
        setupToolbar(getString(R.string.title_semester), true);

        tvHeader = findViewById(R.id.tvHeader);
        tvListNote = findViewById(R.id.tvListNote);
        tvProgressTitle = findViewById(R.id.tvProgressTitle);
        tvProgress = findViewById(R.id.tvProgress);
        llProgress = findViewById(R.id.llProgress);
        progress = findViewById(R.id.progress);
        btnProgressAction = findViewById(R.id.btnProgressAction);
        btnRefreshList = findViewById(R.id.btnRefreshList);

        tvHeader.setText("目前使用：" + repo.semesterLabel() + " 學期（" + repo.sourceLabel() + "）\n"
                + "點學期切換；沒下載過的學期會從學校網站下載，長按可重新下載或刪除。");

        adapter = new SimpleRowAdapter(new ArrayList<>(), row -> onSemesterClick(row.key));
        adapter.setOnLongClick(row -> onSemesterLongClick(row.key));
        RecyclerView rv = findViewById(R.id.rv);
        rv.setLayoutManager(new LinearLayoutManager(this));
        rv.setAdapter(adapter);

        btnRefreshList.setOnClickListener(v -> fetchSemesterList(true));
        rebuildList();
        // 沒抓過學期清單時自動抓一次
        if (store.semesterOptionsJson() == null) fetchSemesterList(false);
    }

    @Override
    protected void onStart() {
        super.onStart();
        CrawlManager.get().addListener(this);
    }

    @Override
    protected void onStop() {
        super.onStop();
        CrawlManager.get().removeListener(this);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
        main.removeCallbacksAndMessages(null);
    }

    // ---------- 學期清單 ----------

    /** 學期代碼 → 學校的顯示名稱（例如 115(上)）。 */
    private Map<String, String> knownSemesters() {
        TreeMap<String, String> map = new TreeMap<>((a, b) -> b.compareTo(a));   // 新的在上面
        String json = store.semesterOptionsJson();
        if (json != null) {
            try {
                JSONArray arr = new JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    map.put(o.getString("value"), o.optString("label", ""));
                }
            } catch (JSONException ignored) {
            }
        }
        if (!map.containsKey(CourseRepository.BUNDLED_SEMESTER)) map.put(CourseRepository.BUNDLED_SEMESTER, "");
        // 已下載但不在清單上的學期也列出來
        File[] files = getFilesDir().listFiles();
        if (files != null) {
            for (File f : files) {
                String n = f.getName();
                if (n.startsWith("courses_") && n.endsWith(".json")) {
                    String sem = n.substring(8, n.length() - 5);
                    if (!map.containsKey(sem)) map.put(sem, "");
                }
            }
        }
        LinkedHashMap<String, String> out = new LinkedHashMap<>();
        out.putAll(map);
        return out;
    }

    private void rebuildList() {
        String current = store.currentSemester();
        CrawlManager.State st = CrawlManager.get().state();
        List<SimpleRowAdapter.Row> rows = new ArrayList<>();
        for (Map.Entry<String, String> e : knownSemesters().entrySet()) {
            String sem = e.getKey();
            String title = CourseRepository.semesterLabel(sem) + " 學期"
                    + (e.getValue().isEmpty() ? "" : "　" + e.getValue());
            StringBuilder sub = new StringBuilder();
            boolean downloaded = CourseRepository.isDownloaded(this, sem);
            if (downloaded) {
                String[] meta = store.semesterMeta(sem);
                sub.append("已下載");
                if (meta != null) sub.append(" · ").append(meta[1]).append(" 門 · ")
                        .append(meta[0].length() >= 10 ? meta[0].substring(0, 10) : meta[0]);
            } else if (CourseRepository.isBundled(sem)) {
                sub.append("內建（離線可用）");
            } else {
                sub.append("尚未下載，點一下從學校網站下載");
            }
            int n = store.scheduleCountOf(sem);
            if (n > 0) sub.append(" · 課表 ").append(n).append(" 門");

            String trailing;
            if (st.status == CrawlManager.Status.RUNNING && sem.equals(st.semester)) trailing = "下載中";
            else if (sem.equals(current)) trailing = "使用中";
            else if (CourseRepository.isAvailable(this, sem)) trailing = "切換";
            else trailing = "下載";
            rows.add(new SimpleRowAdapter.Row(sem, title, sub.toString(), trailing));
        }
        adapter.setRows(rows);
        String json = store.semesterOptionsJson();
        tvListNote.setText(json == null ? "尚未取得學校的學期清單" : "學期清單來自學校課程查詢網站");
    }

    private void fetchSemesterList(boolean userAsked) {
        if (fetchingList) return;
        fetchingList = true;
        btnRefreshList.setEnabled(false);
        tvListNote.setText("正在從學校網站取得學期清單…");
        String anySem = store.currentSemester();
        executor.execute(() -> {
            String error = null;
            try {
                List<CourseParser.SemesterOption> opts = new NutcCrawler().fetchSemesterOptions(anySem);
                if (opts.isEmpty()) {
                    error = "學校網頁上找不到學期清單";
                } else {
                    JSONArray arr = new JSONArray();
                    for (CourseParser.SemesterOption o : opts) {
                        JSONObject j = new JSONObject();
                        j.put("value", o.value);
                        j.put("label", o.label);
                        arr.put(j);
                    }
                    store.saveSemesterOptionsJson(arr.toString());
                }
            } catch (Exception e) {
                error = "無法連線學校網站（" + e.getMessage() + "）";
            }
            String err = error;
            main.post(() -> {
                fetchingList = false;
                if (isFinishing() || isDestroyed()) return;
                btnRefreshList.setEnabled(true);
                rebuildList();
                if (err != null) {
                    tvListNote.setText("無法更新學期清單，先顯示已知學期");
                    if (userAsked) toast(err);
                }
            });
        });
    }

    // ---------- 點選 ----------

    private void onSemesterClick(String sem) {
        if (CrawlManager.get().isRunning() && sem.equals(CrawlManager.get().state().semester)) {
            toast("這個學期正在下載中");
            return;
        }
        if (sem.equals(store.currentSemester())) {
            toast("已經是目前使用的學期");
            return;
        }
        if (CourseRepository.isAvailable(this, sem)) {
            switchTo(sem);
        } else {
            confirmDownload(sem, false);
        }
    }

    private void onSemesterLongClick(String sem) {
        List<String> items = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        items.add(CourseRepository.isDownloaded(this, sem) || CourseRepository.isBundled(sem)
                ? "重新下載（更新資料）" : "下載");
        actions.add(() -> confirmDownload(sem, true));
        if (CourseRepository.isDownloaded(this, sem)) {
            boolean bundled = CourseRepository.isBundled(sem);
            boolean current = sem.equals(store.currentSemester());
            if (bundled || !current) {
                items.add(bundled ? "刪除下載的資料（改回內建版本）" : "刪除下載的資料");
                actions.add(() -> deleteDownload(sem));
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(CourseRepository.semesterLabel(sem) + " 學期")
                .setItems(items.toArray(new String[0]), (d, which) -> actions.get(which).run())
                .show();
    }

    private void confirmDownload(String sem, boolean redownload) {
        if (CrawlManager.get().isRunning()) {
            toast("已經有學期在下載中，請等它完成或取消");
            return;
        }
        String label = CourseRepository.semesterLabel(sem);
        new MaterialAlertDialogBuilder(this)
                .setTitle((redownload ? "重新下載 " : "下載 ") + label + " 學期")
                .setMessage("會從學校公開課程查詢網站逐班抓取課程，約需 5～7 分鐘，需要網路連線。\n\n"
                        + "下載期間請讓 App 留在前景，下載完成後就能離線使用。")
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton("開始下載", (d, w) -> {
                    shownDoneFor = null;
                    CrawlManager.get().start(this, sem);
                })
                .show();
    }

    private void deleteDownload(String sem) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("刪除 " + CourseRepository.semesterLabel(sem) + " 學期的下載資料")
                .setMessage("課表與收藏會保留，之後重新下載即可再使用。")
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton("刪除", (d, w) -> {
                    CourseRepository.deleteDownloaded(this, sem);
                    store.clearSemesterMeta(sem);
                    CourseRepository.invalidate();
                    if (sem.equals(store.currentSemester())) {
                        restartHome();   // 內建學期改回內建版本，重新載入
                    } else {
                        rebuildList();
                    }
                })
                .show();
    }

    private void switchTo(String sem) {
        store.setCurrentSemester(sem);
        CourseRepository.invalidate();
        toast("已切換到 " + CourseRepository.semesterLabel(sem) + " 學期");
        restartHome();
    }

    /** 清掉舊畫面重開首頁，讓所有畫面改用新學期的資料。 */
    private void restartHome() {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(i);
        finish();
    }

    // ---------- 下載進度 ----------

    @Override
    public void onStateChanged(CrawlManager.State s) {
        if (s.status == CrawlManager.Status.RUNNING) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        if (s.status == CrawlManager.Status.IDLE) {
            llProgress.setVisibility(View.GONE);
            rebuildList();
            return;
        }
        llProgress.setVisibility(View.VISIBLE);
        String label = CourseRepository.semesterLabel(s.semester);
        switch (s.status) {
            case RUNNING:
                tvProgressTitle.setText("正在下載 " + label + " 學期");
                progress.setVisibility(View.VISIBLE);
                if (s.total > 0) {
                    progress.setIndeterminate(false);
                    progress.setProgressCompat(s.index * 100 / s.total, true);
                } else {
                    progress.setIndeterminate(true);
                }
                tvProgress.setText(s.message + (s.courses > 0 ? "\n目前已抓到 " + s.courses + " 門課" : ""));
                btnProgressAction.setText("取消下載");
                btnProgressAction.setOnClickListener(v -> CrawlManager.get().cancel());
                break;
            case DONE:
                tvProgressTitle.setText(label + " 學期下載完成");
                progress.setIndeterminate(false);
                progress.setProgressCompat(100, false);
                tvProgress.setText(s.message);
                btnProgressAction.setText("關閉");
                btnProgressAction.setOnClickListener(v -> CrawlManager.get().acknowledge());
                if (!s.semester.equals(shownDoneFor)) {
                    shownDoneFor = s.semester;
                    offerSwitchAfterDownload(s);
                }
                break;
            default:   // ERROR / CANCELLED
                tvProgressTitle.setText(s.status == CrawlManager.Status.CANCELLED
                        ? label + " 學期已取消下載" : label + " 學期下載失敗");
                progress.setVisibility(View.GONE);
                tvProgress.setText(s.message);
                btnProgressAction.setText("關閉");
                btnProgressAction.setOnClickListener(v -> CrawlManager.get().acknowledge());
                break;
        }
        rebuildList();
    }

    private void offerSwitchAfterDownload(CrawlManager.State s) {
        String sem = s.semester;
        if (sem.equals(store.currentSemester())) {
            // 重新下載的是目前學期：直接重新載入
            CrawlManager.get().acknowledge();
            toast("已更新 " + CourseRepository.semesterLabel(sem) + " 學期的資料");
            restartHome();
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("下載完成")
                .setMessage(s.message + "\n\n要切換到 " + CourseRepository.semesterLabel(sem) + " 學期嗎？")
                .setNegativeButton("先不要", (d, w) -> CrawlManager.get().acknowledge())
                .setPositiveButton("切換", (d, w) -> {
                    CrawlManager.get().acknowledge();
                    switchTo(sem);
                })
                .show();
    }
}
