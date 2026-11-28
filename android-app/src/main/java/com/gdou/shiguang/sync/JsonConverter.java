package com.gdou.shiguang.sync;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把正方查询接口返回的 JSON 转成拾光课程表导入模型。
 * 支持两种形态：
 * 1. 课表型（kbList / items，每条含 xqj/jc/zcd）；
 * 2. 选课记录型（每条含 sksj="星期二第9-10节{8周};星期六第3-4节{2-4周(双)}"，一门课可有多个时间段）。
 * 只提取课程字段；姓名/学号/手机/身份证等身份字段一律不进入输出。
 */
final class JsonConverter {
    private JsonConverter() {}

    static final String[] ALIAS_NAME = {"kcmc", "xskcmc", "courseName", "course_name", "课程名称", "课程名", "课程", "name", "kcm"};
    // 选课记录里 xm 是学生姓名，绝不能当教师；教师用 jsmc / jsxx
    static final String[] ALIAS_TEACHER_SAFE = {"jsmc", "jsxm", "jskxm", "jxjsxm", "teacherName", "teacher", "任课教师", "教师", "老师"};
    static final String[] ALIAS_TEACHER_ALL = {"jsmc", "jsxm", "jskxm", "jxjsxm", "teacherName", "teacher", "xm", "任课教师", "教师", "老师"};
    static final String[] ALIAS_DAY = {"xqj", "xqjmc", "weekday", "dayOfWeek", "day", "星期", "星期几", "周几", "xq"};
    static final String[] ALIAS_PERIOD = {"jc", "jcs", "skjc", "periods", "section", "节次", "节", "上课节次", "jcmc"};
    static final String[] ALIAS_WEEKS = {"zcd", "zcmc", "zcdmc", "qsjsz", "weeks", "week", "周次", "周数", "周"};
    static final String[] ALIAS_PLACE = {"cdmc", "jxdd", "jxcdmc", "classroom", "location", "room", "place", "地点", "教室", "上课地点"};
    static final String[] ALIAS_CREDIT = {"xf", "credit", "credits", "学分"};
    static final String[] ALIAS_NATURE = {"kcxzmc", "kcxz", "kklxmc", "kclbmc", "kcfl", "courseNature", "nature", "课程性质", "课程类型", "类别"};
    static final String[] ALIAS_GRADE = {"cj", "zcj", "bfzcj", "grade", "score", "成绩", "分数"};
    static final String[] ALIAS_GPA = {"jd", "gradePoint", "grade_point", "gpa", "绩点"};
    static final String[] ALIAS_TERM = {"xnxqmc", "xnmc", "xqmmc", "term", "semester", "学年学期", "学期", "学年"};
    static final String[] ALIAS_SKSJ = {"sksj", "skjcsj", "上课时间", "上课时间地点"};

    private static final String[] PUBLIC_PATTERNS = {
            "公选", "公共选修", "公共任选", "全校选修", "通识", "任选", "公共课", "选修课"
    };

    private static final int[][] SLOTS = {
            {1, 8, 10, 8, 55}, {2, 9, 0, 9, 45}, {3, 10, 15, 11, 0},
            {4, 11, 5, 11, 50}, {5, 14, 30, 15, 15}, {6, 15, 20, 16, 5},
            {7, 16, 30, 17, 15}, {8, 17, 20, 18, 5}, {9, 19, 30, 20, 15},
            {10, 20, 25, 21, 10},
    };

    static final class Result {
        JSONObject doc;
        String csv;
        String txt;
        int courseCount;
        int publicCount;
        int gradedCount;
        double totalCredits;
        double averageGpa;
        List<String> issues = new ArrayList<>();
    }

    private static final class Session {
        int day;
        int[] sec = new int[]{0, 0};
        List<Integer> weeks = new ArrayList<>();
    }

    static Result convert(String raw, String semesterStartDate) throws Exception {
        String jsonText = extractJson(raw);
        Object parsed = new JSONTokener(jsonText).nextValue();
        JSONArray items = findItems(parsed);
        Result result = new Result();

        List<JSONObject> courses = new ArrayList<>();
        Map<String, JSONObject> publicRows = new LinkedHashMap<>();
        Map<String, Integer> colorMap = new LinkedHashMap<>();

        for (int i = 0; i < items.length(); i++) {
            Object itemObj = items.opt(i);
            if (!(itemObj instanceof JSONObject)) continue;
            JSONObject item = (JSONObject) itemObj;

            String name = first(item, ALIAS_NAME);
            if (name.isEmpty()) continue; // 纯噪声行（如分页信息对象）直接忽略

            String teacher = teacherOf(item);
            String place = first(item, ALIAS_PLACE);
            String creditText = first(item, ALIAS_CREDIT);
            String nature = first(item, ALIAS_NATURE);
            String grade = first(item, ALIAS_GRADE);
            String gpaText = first(item, ALIAS_GPA);
            String term = first(item, ALIAS_TERM);

            boolean selection = isSelectionRecord(item);
            if (!colorMap.containsKey(name)) colorMap.put(name, colorMap.size() % 12);
            int color = colorMap.get(name);

            if (selection) {
                String sksj = first(item, ALIAS_SKSJ);
                String qsjsz = first(item, new String[]{"qsjsz"});
                if (sksj.isEmpty()) {
                    result.issues.add(name + "：无固定上课时间（如实习/课外环节），不进课表");
                } else {
                    String[] sessions = sksj.split("[;；]");
                    String[] places = place.isEmpty() ? new String[0] : place.split("[;；]");
                    for (int s = 0; s < sessions.length; s++) {
                        Session ps = parseSession(sessions[s], qsjsz);
                        if (ps.day == 0 || ps.sec[0] == 0) {
                            result.issues.add(name + "：时间段无法识别（原文：" + sessions[s].trim() + "）");
                            continue;
                        }
                        String pos = (s < places.length && !places[s].trim().isEmpty())
                                ? places[s].trim()
                                : (places.length == 1 && sessions.length == 1 ? place : "");
                        addCourse(courses, name, teacher, pos, ps.day, ps.sec, ps.weeks, creditText, color);
                    }
                }
            } else {
                String periodText = first(item, ALIAS_PERIOD);
                String weekText = first(item, ALIAS_WEEKS);
                int day = parseDay(first(item, ALIAS_DAY));
                int[] sec = parsePeriod(periodText);
                List<Integer> weeks = parseWeeks(weekText);
                if (day == 0) result.issues.add(name + "：星期无法识别");
                if (sec[0] == 0) result.issues.add(name + "：节次无法识别");
                if (weeks.isEmpty()) result.issues.add(name + "：周次无法识别（原文：" + weekText + "）");
                addCourse(courses, name, teacher, place, day, sec, weeks, creditText, color);
            }

            // 公选课计分：按课程去重，一门课多个时间段只算一次学分
            if (isPublicElective(nature) && !publicRows.containsKey(name)) {
                double gpa = toDouble(gpaText);
                JSONObject row = new JSONObject();
                row.put("name", name);
                row.put("nature", nature);
                row.put("credit", toDouble(creditText));
                row.put("grade", grade);
                row.put("gradePoint", Double.isNaN(gpa) ? "" : String.valueOf(gpa));
                row.put("term", term);
                row.put("weeksText", selection ? first(item, new String[]{"qsjsz"}) : first(item, ALIAS_WEEKS));
                publicRows.put(name, row);
            }
        }

        if (courses.isEmpty()) {
            throw new Exception("没有解析出任何可排课的时间段。"
                    + (result.issues.isEmpty() ? "" : "原因：" + result.issues.get(0)
                    + (result.issues.size() > 1 ? " 等 " + result.issues.size() + " 条" : "")));
        }

        JSONObject config = new JSONObject();
        config.put("semesterStartDate", semesterStartDate == null || semesterStartDate.trim().isEmpty()
                ? JSONObject.NULL : semesterStartDate.trim());
        config.put("semesterTotalWeeks", 20);
        config.put("defaultClassDuration", 45);
        config.put("defaultBreakDuration", 10);
        config.put("firstDayOfWeek", 1);

        JSONArray timeSlots = new JSONArray();
        for (int[] slot : SLOTS) {
            JSONObject s = new JSONObject();
            s.put("number", slot[0]);
            s.put("startTime", String.format("%02d:%02d", slot[1], slot[2]));
            s.put("endTime", String.format("%02d:%02d", slot[3], slot[4]));
            s.put("alias", JSONObject.NULL);
            timeSlots.put(s);
        }

        JSONObject doc = new JSONObject();
        doc.put("courses", new JSONArray(courses));
        doc.put("timeSlots", timeSlots);
        doc.put("config", config);
        doc.put("comboSchedule", JSONObject.NULL);

        result.doc = doc;
        result.courseCount = courses.size();
        buildReport(result, new ArrayList<>(publicRows.values()));
        return result;
    }

    private static void addCourse(List<JSONObject> courses, String name, String teacher, String place,
                                  int day, int[] sec, List<Integer> weeks, String creditText, int color) throws Exception {
        JSONObject course = new JSONObject();
        course.put("name", name);
        course.put("teacher", teacher.isEmpty() ? JSONObject.NULL : teacher);
        course.put("position", place.isEmpty() ? JSONObject.NULL : place);
        course.put("day", day == 0 ? JSONObject.NULL : day);
        course.put("startSection", sec[0] == 0 ? JSONObject.NULL : sec[0]);
        course.put("endSection", sec[1] == 0 ? JSONObject.NULL : sec[1]);
        course.put("weeks", new JSONArray(weeks));
        course.put("isCustomTime", false);
        course.put("customStartTime", JSONObject.NULL);
        course.put("customEndTime", JSONObject.NULL);
        course.put("color", color);
        course.put("remark", JSONObject.NULL);
        course.put("credit", creditText.isEmpty() ? JSONObject.NULL : creditText);
        courses.add(course);
    }

    /** 节次对应的上课开始时间，供课表预览显示。 */
    static String slotStartTime(int number) {
        for (int[] s : SLOTS) {
            if (s[0] == number) return String.format("%02d:%02d", s[1], s[2]);
        }
        return "";
    }

    /** 选课记录型：xm 是学生姓名，教师必须取 jsmc / jsxx。 */
    private static String teacherOf(JSONObject item) {
        String jsmc = first(item, new String[]{"jsmc"});
        if (!jsmc.isEmpty()) return jsmc;
        String jsxx = first(item, new String[]{"jsxx"});
        if (!jsxx.isEmpty()) {
            String[] parts = jsxx.split("/");
            if (parts.length >= 2 && !parts[1].trim().isEmpty()) return parts[1].trim();
            return jsxx.trim();
        }
        boolean selection = isSelectionRecord(item);
        return first(item, selection ? ALIAS_TEACHER_SAFE : ALIAS_TEACHER_ALL);
    }

    private static boolean isSelectionRecord(JSONObject item) {
        return item.has("xh_id") || item.has("xh") || item.has("bjmc")
                || item.has("sksj") || item.has("xkcx_id");
    }

    private static void buildReport(Result result, List<JSONObject> rows) {
        StringBuilder csv = new StringBuilder("\ufeff课程名称,课程性质,学分,成绩,绩点,学期,周次\n");
        StringBuilder txt = new StringBuilder();
        double total = 0;
        int graded = 0;
        int gpaCount = 0;
        double gpaSum = 0;
        for (JSONObject row : rows) {
            double credit = row.optDouble("credit", 0);
            total += credit;
            String grade = row.optString("grade", "");
            double gpa = row.optDouble("gradePoint", Double.NaN);
            if (!grade.trim().isEmpty()) graded++;
            if (!Double.isNaN(gpa)) {
                gpaSum += gpa;
                gpaCount++;
            }
            csv.append(csvCell(row.optString("name", ""))).append(',')
                    .append(csvCell(row.optString("nature", ""))).append(',')
                    .append(csvCell(credit == 0 ? "" : String.valueOf(credit))).append(',')
                    .append(csvCell(grade)).append(',')
                    .append(csvCell(Double.isNaN(gpa) ? "" : String.valueOf(gpa))).append(',')
                    .append(csvCell(row.optString("term", ""))).append(',')
                    .append(csvCell(row.optString("weeksText", ""))).append('\n');
        }
        result.publicCount = rows.size();
        result.totalCredits = total;
        result.gradedCount = graded;
        result.averageGpa = gpaCount > 0 ? gpaSum / gpaCount : Double.NaN;

        txt.append("广东海洋大学 · 公选课计分报告\n");
        txt.append("生成时间：").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA)
                .format(new java.util.Date())).append('\n');
        txt.append("公选课门数：").append(rows.size()).append('\n');
        txt.append("认定学分：").append(String.format("%.1f", total)).append('\n');
        txt.append("有成绩门数：").append(graded).append('\n');
        if (!Double.isNaN(result.averageGpa)) {
            txt.append("平均绩点：").append(String.format("%.2f", result.averageGpa)).append('\n');
        }
        txt.append("\n逐门明细\n");
        for (JSONObject row : rows) {
            txt.append("· ").append(row.optString("name", ""))
                    .append(" | ").append(row.optString("nature", ""))
                    .append(" | ").append(row.optDouble("credit", 0)).append(" 学分")
                    .append(" | 成绩 ").append(row.optString("grade", "—"))
                    .append(" | 绩点 ").append(row.optString("gradePoint", "—"))
                    .append('\n');
        }
        result.csv = csv.toString();
        result.txt = txt.toString();
    }

    private static String csvCell(String s) {
        if (s == null) s = "";
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    private static boolean isPublicElective(String nature) {
        if (nature == null || nature.isEmpty()) return false;
        if (nature.contains("专业")) return false; // 专业任选/专业选修不算校公选
        for (String p : PUBLIC_PATTERNS) if (nature.contains(p)) return true;
        return false;
    }

    private static double toDouble(String s) {
        if (s == null || s.trim().isEmpty()) return Double.NaN;
        Matcher m = Pattern.compile("-?\\d+(?:\\.\\d+)?").matcher(s);
        return m.find() ? Double.parseDouble(m.group()) : Double.NaN;
    }

    private static String extractJson(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        while (!s.isEmpty() && (s.charAt(0) == '\ufeff' || Character.isWhitespace(s.charAt(0)))) s = s.substring(1);
        int firstObj = s.indexOf('{');
        int firstArr = s.indexOf('[');
        int start;
        if (firstObj < 0) start = firstArr;
        else if (firstArr < 0) start = firstObj;
        else start = Math.min(firstObj, firstArr);
        if (start <= 0) return s;
        int endObj = s.lastIndexOf('}');
        int endArr = s.lastIndexOf(']');
        int end = Math.max(endObj, endArr);
        return end > start ? s.substring(start, end + 1) : s.substring(start);
    }

    private static JSONArray findItems(Object parsed) {
        if (parsed instanceof JSONArray) return (JSONArray) parsed;
        if (!(parsed instanceof JSONObject)) return new JSONArray();
        JSONObject root = (JSONObject) parsed;
        String[] keys = {"kbList", "items", "rows", "list", "records", "data", "result", "queryModel", "courseList", "courses"};
        for (String key : keys) {
            if (!root.has(key)) continue;
            Object v = root.opt(key);
            if (v instanceof JSONArray) return (JSONArray) v;
            if (v instanceof JSONObject) {
                JSONArray nested = findItems(v);
                if (nested.length() > 0) return nested;
            } else if (v instanceof String) {
                try {
                    JSONArray nested = findItems(new JSONTokener((String) v).nextValue());
                    if (nested.length() > 0) return nested;
                } catch (Exception ignored) { }
            }
        }
        if (!first(root, ALIAS_NAME).isEmpty()) {
            JSONArray one = new JSONArray();
            one.put(root);
            return one;
        }
        return new JSONArray();
    }

    private static String first(JSONObject o, String[] aliases) {
        if (o == null) return "";
        for (String alias : aliases) {
            if (o.has(alias) && !o.isNull(alias)) {
                String s = o.optString(alias, "").trim();
                if (!s.isEmpty()) return s;
            }
        }
        JSONArray names = o.names();
        if (names == null) return "";
        for (int i = 0; i < names.length(); i++) {
            String key = names.optString(i, "");
            for (String alias : aliases) {
                if (alias.equalsIgnoreCase(key)) {
                    String s = o.optString(key, "").trim();
                    if (!s.isEmpty()) return s;
                }
            }
        }
        return "";
    }

    /** 解析单条上课时间："星期二第9-10节{8周}" → 星期二 / 9-10 节 / 第8周。 */
    private static Session parseSession(String s, String fallbackWeeks) {
        Session ps = new Session();
        if (s == null || s.trim().isEmpty()) return ps;
        String t = s.trim();
        String head = t;
        String weekPart = "";
        int b1 = t.indexOf('{');
        if (b1 >= 0) {
            head = t.substring(0, b1);
            int b2 = t.indexOf('}', b1);
            weekPart = b2 > b1 ? t.substring(b1 + 1, b2) : "";
        }
        ps.day = parseDay(head);
        ps.sec = parsePeriod(head);
        ps.weeks = weekPart.trim().isEmpty() ? parseWeeks(fallbackWeeks) : parseWeeks(weekPart);
        return ps;
    }

    private static int[] parsePeriod(String s) {
        if (s == null || s.trim().isEmpty()) return new int[]{0, 0};
        Matcher m = Pattern.compile("\\d+").matcher(s);
        List<Integer> nums = new ArrayList<>();
        while (m.find()) {
            int v = Integer.parseInt(m.group());
            if (v > 0 && v <= 20) nums.add(v);
        }
        if (nums.isEmpty()) return new int[]{0, 0};
        if (nums.size() == 1) return new int[]{nums.get(0), nums.get(0)};
        return new int[]{nums.get(0), nums.get(1)};
    }

    /** 周次解析，支持：1-16周、1,3,5、2-4周(双)、7周、10-12周(单)。单双按片段生效。 */
    private static List<Integer> parseWeeks(String s) {
        Set<Integer> set = new TreeSet<>();
        if (s == null || s.trim().isEmpty()) return new ArrayList<>(set);
        String t = s.replace("周", "").replace("第", "").replace("至", "-")
                .replace("—", "-").replace("–", "-").replace("～", "-").replace("~", "-");
        String[] parts = t.split("[,，、;；\\s]+");
        for (String part : parts) {
            if (part.isEmpty()) continue;
            boolean odd = part.contains("单");
            boolean even = part.contains("双");
            String cleaned = part.replace("单", "").replace("双", "")
                    .replace("(", "").replace(")", "")
                    .replace("（", "").replace("）", "").trim();
            if (cleaned.isEmpty()) continue;
            Matcher range = Pattern.compile("^(\\d+)\\s*-\\s*(\\d+)$").matcher(cleaned);
            if (range.find()) {
                int a = Integer.parseInt(range.group(1));
                int b = Integer.parseInt(range.group(2));
                if (a > b) { int tmp = a; a = b; b = tmp; }
                for (int i = a; i <= b; i++) {
                    if (i <= 0 || i > 30) continue;
                    if (odd && i % 2 == 0) continue;
                    if (even && i % 2 == 1) continue;
                    set.add(i);
                }
            } else {
                Matcher one = Pattern.compile("\\d+").matcher(cleaned);
                while (one.find()) {
                    int v = Integer.parseInt(one.group());
                    if (v > 0 && v <= 30) set.add(v);
                }
            }
        }
        return new ArrayList<>(set);
    }

    private static int parseDay(String s) {
        if (s == null || s.trim().isEmpty()) return 0;
        Matcher m = Pattern.compile("(?:周|星期|礼拜)\\s*([一二三四五六日天1-7])").matcher(s);
        if (m.find()) return dayNumber(m.group(1));
        String trimmed = s.trim();
        if (trimmed.matches("[1-7]")) return Integer.parseInt(trimmed);
        String lower = trimmed.toLowerCase();
        if (lower.contains("mon")) return 1;
        if (lower.contains("tue")) return 2;
        if (lower.contains("wed")) return 3;
        if (lower.contains("thu")) return 4;
        if (lower.contains("fri")) return 5;
        if (lower.contains("sat")) return 6;
        if (lower.contains("sun")) return 7;
        return 0;
    }

    private static int dayNumber(String s) {
        if (s.length() == 1) {
            char c = s.charAt(0);
            if (c >= '1' && c <= '7') return c - '0';
        }
        switch (s) {
            case "一": return 1;
            case "二": return 2;
            case "三": return 3;
            case "四": return 4;
            case "五": return 5;
            case "六": return 6;
            case "日": case "天": return 7;
            default: return 0;
        }
    }
}
