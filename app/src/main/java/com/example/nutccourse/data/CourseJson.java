package com.example.nutccourse.data;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;

/** 把課程清單寫成 JSON（格式與 assets 內建檔相同），下載的學期用這個存到手機。 */
public final class CourseJson {
    private CourseJson() {
    }

    public static String write(List<Course> courses, String semester, String updatedAt) throws JSONException {
        JSONArray arr = new JSONArray();
        for (Course c : courses) arr.put(toJson(c));
        JSONObject root = new JSONObject();
        root.put("semester", semester);
        root.put("updated_at", updatedAt);
        root.put("count", courses.size());
        root.put("courses", arr);
        return root.toString();
    }

    private static JSONObject toJson(Course c) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("course_id", c.id);
        o.put("ccid", c.ccid);
        o.put("course_name", n(c.name));
        o.put("class_name", n(c.className));
        o.put("dept", n(c.dept));
        o.put("teacher", n(c.teacher));
        o.put("type", n(c.type));
        o.put("credits", c.credits);
        o.put("hours", c.hours);
        o.put("group", n(c.group));
        o.put("category", n(c.category));
        o.put("pe_activity", n(c.peActivity));
        o.put("remark", n(c.remark));
        o.put("merged_note", n(c.mergedNote));
        o.put("year_long", c.yearLong);
        o.put("english_taught", c.englishTaught);
        o.put("open_for_other_departments", c.openForOther);
        o.put("students", c.students);
        o.put("capacity_min", c.capacityMin);
        o.put("capacity_max", c.capacityMax);
        JSONObject program = new JSONObject();
        program.put("track", n(c.track));
        program.put("grade", c.grade > 0 ? (Object) c.grade : JSONObject.NULL);
        o.put("program", program);
        o.put("raw_time", n(c.rawTime));
        JSONArray sessions = new JSONArray();
        if (c.sessions != null) {
            for (Session s : c.sessions) {
                JSONObject so = new JSONObject();
                so.put("day", s.day);
                JSONArray ps = new JSONArray();
                for (int p : s.periods) ps.put(p);
                so.put("periods", ps);
                so.put("classroom", n(s.classroom));
                sessions.put(so);
            }
        }
        o.put("sessions", sessions);
        o.put("no_schedule", c.noSchedule);
        o.put("parse_error", c.parseError);
        return o;
    }

    /** Android 的 JSONObject.put(key, null) 會刪掉欄位，所以要用 JSONObject.NULL。 */
    private static Object n(String s) {
        return s == null ? JSONObject.NULL : s;
    }
}
