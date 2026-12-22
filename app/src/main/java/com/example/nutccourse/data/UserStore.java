package com.example.nutccourse.data;

import android.content.Context;
import android.content.SharedPreferences;

import com.example.nutccourse.logic.FilterCriteria;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 使用者資料（對應網頁版 storage.js 的 localStorage）：
 * 課表、收藏、篩選條件、顯示設定、目前學期。全部存在 SharedPreferences。
 * 課表與收藏每個學期各存一份（key 後面加學期代碼），切換學期不會混在一起。
 * 讀到壞掉的 JSON 一律當成空值，不讓 App 因此閃退。
 */
public class UserStore {
    private static final String PREFS = "nutc_course_store";
    private static final String KEY_SCHEDULE = "schedule_ids";      // 實際 key：schedule_ids_1151
    private static final String KEY_FAVORITES = "favorite_ids";     // 實際 key：favorite_ids_1151
    private static final String KEY_CURRENT_SEMESTER = "current_semester";
    private static final String KEY_SEMESTER_OPTIONS = "semester_options_json";
    private static final String KEY_FILTER = "filter_json";
    private static final String KEY_SHOW_WEEKEND = "show_weekend";
    private static final String KEY_DEFAULT_ANY = "default_match_any";

    private final SharedPreferences prefs;

    public UserStore(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        migrateSingleSemester();
    }

    /** 舊版只有 115-1，課表與收藏存在沒有學期代碼的 key，搬到 _1151。 */
    private void migrateSingleSemester() {
        SharedPreferences.Editor ed = null;
        for (String key : new String[]{KEY_SCHEDULE, KEY_FAVORITES}) {
            String old = prefs.getString(key, null);
            if (old == null) continue;
            if (ed == null) ed = prefs.edit();
            String newKey = key + "_" + CourseRepository.BUNDLED_SEMESTER;
            if (prefs.getString(newKey, null) == null) ed.putString(newKey, old);
            ed.remove(key);
        }
        if (ed != null) ed.apply();
    }

    // ---------- 目前學期 ----------

    public String currentSemester() {
        return prefs.getString(KEY_CURRENT_SEMESTER, CourseRepository.BUNDLED_SEMESTER);
    }

    public void setCurrentSemester(String sem) {
        prefs.edit().putString(KEY_CURRENT_SEMESTER, sem).apply();
    }

    /** 上次從學校網站抓到的學期清單（JSON 字串），沒有時回傳 null。 */
    public String semesterOptionsJson() {
        return prefs.getString(KEY_SEMESTER_OPTIONS, null);
    }

    public void saveSemesterOptionsJson(String json) {
        prefs.edit().putString(KEY_SEMESTER_OPTIONS, json).apply();
    }

    /** 下載完成時記下「更新時間|課程數」，學期清單畫面不用讀整個檔就能顯示。 */
    public void saveSemesterMeta(String sem, String updatedAt, int count) {
        prefs.edit().putString("semester_meta_" + sem, updatedAt + "|" + count).apply();
    }

    /** 回傳 {更新時間, 課程數}；沒有記錄時回傳 null。 */
    public String[] semesterMeta(String sem) {
        String v = prefs.getString("semester_meta_" + sem, null);
        if (v == null || !v.contains("|")) return null;
        return v.split("\\|", 2);
    }

    public void clearSemesterMeta(String sem) {
        prefs.edit().remove("semester_meta_" + sem).apply();
    }

    private String scheduleKey() {
        return KEY_SCHEDULE + "_" + currentSemester();
    }

    private String favoritesKey() {
        return KEY_FAVORITES + "_" + currentSemester();
    }

    /** 某學期的課表門數（學期清單畫面顯示用）。 */
    public int scheduleCountOf(String sem) {
        return readIds(KEY_SCHEDULE + "_" + sem).size();
    }

    // ---------- 課表 ----------

    public LinkedHashSet<String> scheduleIds() {
        return readIds(scheduleKey());
    }

    public boolean inSchedule(String id) {
        return scheduleIds().contains(id);
    }

    public void addToSchedule(String id) {
        LinkedHashSet<String> ids = scheduleIds();
        ids.add(id);
        writeIds(scheduleKey(), ids);
    }

    public void removeFromSchedule(String id) {
        LinkedHashSet<String> ids = scheduleIds();
        ids.remove(id);
        writeIds(scheduleKey(), ids);
    }

    public void clearSchedule() {
        prefs.edit().remove(scheduleKey()).apply();
    }

    // ---------- 收藏 ----------

    public LinkedHashSet<String> favoriteIds() {
        return readIds(favoritesKey());
    }

    public boolean isFavorite(String id) {
        return favoriteIds().contains(id);
    }

    /** 切換收藏狀態，回傳切換後是否為收藏。 */
    public boolean toggleFavorite(String id) {
        LinkedHashSet<String> ids = favoriteIds();
        boolean nowFav;
        if (ids.contains(id)) {
            ids.remove(id);
            nowFav = false;
        } else {
            ids.add(id);
            nowFav = true;
        }
        writeIds(favoritesKey(), ids);
        return nowFav;
    }

    public void clearFavorites() {
        prefs.edit().remove(favoritesKey()).apply();
    }

    // ---------- 篩選條件 ----------

    public FilterCriteria loadFilter() {
        String json = prefs.getString(KEY_FILTER, null);
        FilterCriteria f = FilterCriteria.fromJson(json);
        if (json == null) f.matchAny = defaultMatchAny();
        return f;
    }

    public void saveFilter(FilterCriteria f) {
        prefs.edit().putString(KEY_FILTER, f.toJson()).apply();
    }

    public void resetFilter() {
        prefs.edit().remove(KEY_FILTER).apply();
    }

    // ---------- 顯示設定 ----------

    public boolean showWeekend() {
        return prefs.getBoolean(KEY_SHOW_WEEKEND, false);
    }

    public void setShowWeekend(boolean v) {
        prefs.edit().putBoolean(KEY_SHOW_WEEKEND, v).apply();
    }

    public boolean defaultMatchAny() {
        return prefs.getBoolean(KEY_DEFAULT_ANY, false);
    }

    public void setDefaultMatchAny(boolean v) {
        prefs.edit().putBoolean(KEY_DEFAULT_ANY, v).apply();
    }

    // ---------- 內部 ----------

    private LinkedHashSet<String> readIds(String key) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        String raw = prefs.getString(key, null);
        if (raw == null) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) out.add(arr.getString(i));
        } catch (JSONException | RuntimeException e) {
            // 壞掉的資料直接當空的
        }
        return out;
    }

    private void writeIds(String key, LinkedHashSet<String> ids) {
        JSONArray arr = new JSONArray();
        for (String id : ids) arr.put(id);
        prefs.edit().putString(key, arr.toString()).apply();
    }

    public static List<String> toList(LinkedHashSet<String> set) {
        return new ArrayList<>(set);
    }
}
