package com.whale.studyhelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 单次学习计划运行结果清单（纯 Java，基于 MiniJson 持久化，支持桌面 JVM 单测）。
 *
 * <p>严格区分已确认章节、课程目录读取失败、章节加载/地址失败与闯关未解锁受阻，
 * 避免在存在失败或跳过的轮次结束时错误提示“已全部学完”。
 */
final class PlanRunReport {
    static final String STATUS_CONFIRMED = "CONFIRMED";
    static final String STATUS_CATALOG_FAILED = "CATALOG_FAILED";
    static final String STATUS_CHAPTER_FAILED = "CHAPTER_FAILED";
    static final String STATUS_LOCKED = "LOCKED";

    private static final int MAX_ENTRIES = 200;

    static final class Item {
        String courseKey = "";
        String courseTitle = "";
        String chapterId = "";
        String chapterTitle = "";
        String status = "";
        String reason = "";
        long timestamp = 0L;

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("courseKey", nonNull(courseKey));
            m.put("courseTitle", nonNull(courseTitle));
            m.put("chapterId", nonNull(chapterId));
            m.put("chapterTitle", nonNull(chapterTitle));
            m.put("status", nonNull(status));
            m.put("reason", nonNull(reason));
            m.put("timestamp", Long.valueOf(timestamp));
            return m;
        }
    }

    private long startedAt = 0L;
    private long finishedAt = 0L;
    private int plannedCourseCount = 0;
    private final List<Item> items = new ArrayList<Item>();

    PlanRunReport() {}

    PlanRunReport(long startedAt, int plannedCourseCount) {
        this.startedAt = Math.max(0L, startedAt);
        this.plannedCourseCount = Math.max(0, plannedCourseCount);
    }

    long startedAt() {
        return startedAt;
    }

    long finishedAt() {
        return finishedAt;
    }

    int plannedCourseCount() {
        return plannedCourseCount;
    }

    void markFinished(long now) {
        this.finishedAt = Math.max(0L, now);
    }

    List<Item> items() {
        return Collections.unmodifiableList(new ArrayList<Item>(items));
    }

    boolean isEmpty() {
        return startedAt <= 0L && finishedAt <= 0L && items.isEmpty() && plannedCourseCount <= 0;
    }

    void recordChapterConfirmed(String courseKey, String courseTitle, String chapterId, String chapterTitle, long now) {
        addItem(courseKey, courseTitle, chapterId, chapterTitle, STATUS_CONFIRMED, "", now);
    }

    void recordCourseCatalogFailed(String courseKey, String courseTitle, String reason, long now) {
        addItem(courseKey, courseTitle, "", "", STATUS_CATALOG_FAILED,
                nonNull(reason).trim().isEmpty() ? "目录读取失败" : reason.trim(), now);
    }

    void recordChapterFailed(String courseKey, String courseTitle, String chapterId, String chapterTitle, String reason, long now) {
        addItem(courseKey, courseTitle, chapterId, chapterTitle, STATUS_CHAPTER_FAILED,
                nonNull(reason).trim().isEmpty() ? "章节加载失败" : reason.trim(), now);
    }

    void recordCourseUnlockBlocked(String courseKey, String courseTitle, String reason, long now) {
        addItem(courseKey, courseTitle, "", "", STATUS_LOCKED,
                nonNull(reason).trim().isEmpty() ? "闯关下一节尚未解锁" : reason.trim(), now);
    }

    private void addItem(String courseKey, String courseTitle, String chapterId, String chapterTitle,
                         String status, String reason, long now) {
        Item it = new Item();
        it.courseKey = nonNull(courseKey).trim();
        it.courseTitle = nonNull(courseTitle).trim();
        it.chapterId = nonNull(chapterId).trim();
        it.chapterTitle = nonNull(chapterTitle).trim();
        it.status = nonNull(status).trim();
        it.reason = trimLen(nonNull(reason).trim(), 160);
        it.timestamp = now > 0L ? now : System.currentTimeMillis();
        if (items.size() >= MAX_ENTRIES) {
            items.remove(0);
        }
        items.add(it);
    }

    int confirmedCount() {
        return countStatus(STATUS_CONFIRMED);
    }

    int catalogFailedCount() {
        return countStatus(STATUS_CATALOG_FAILED);
    }

    int chapterFailedCount() {
        return countStatus(STATUS_CHAPTER_FAILED);
    }

    int lockedCount() {
        return countStatus(STATUS_LOCKED);
    }

    int issueCount() {
        return catalogFailedCount() + chapterFailedCount() + lockedCount();
    }

    boolean hasIssues() {
        return issueCount() > 0;
    }

    /** 返回需要重试的课程键列表（按出现顺序去重）。 */
    List<String> failedCourseKeys() {
        Set<String> keys = new LinkedHashSet<String>();
        for (Item it : items) {
            if (it == null || it.courseKey.isEmpty()) continue;
            if (!STATUS_CONFIRMED.equals(it.status)) {
                keys.add(it.courseKey);
            }
        }
        return new ArrayList<String>(keys);
    }

    String summaryTitle() {
        if (hasIssues()) {
            return "本轮学习已结束，有未完成项";
        }
        if (confirmedCount() > 0) {
            return "本轮学习已结束";
        }
        return "本轮学习已结束";
    }

    String summaryMessage() {
        int confirmed = confirmedCount();
        int catFail = catalogFailedCount();
        int chFail = chapterFailedCount();
        int locked = lockedCount();

        if (catFail > 0 || chFail > 0 || locked > 0) {
            List<String> parts = new ArrayList<String>();
            if (confirmed > 0) {
                parts.add(confirmed + " 节已确认");
            }
            if (catFail > 0) {
                parts.add(catFail + " 门目录读取失败");
            }
            if (chFail > 0) {
                parts.add(chFail + " 节加载失败跳过");
            }
            if (locked > 0) {
                parts.add(locked + " 门闯关未解锁");
            }
            return joinParts(parts) + "，请核对或重试";
        }
        if (confirmed > 0) {
            return "已完成 " + confirmed + " 节，进度以学习通平台为准";
        }
        return "所选范围当前无待学章节，进度以学习通平台为准";
    }

    private int countStatus(String target) {
        int c = 0;
        for (Item it : items) {
            if (it != null && target.equals(it.status)) c++;
        }
        return c;
    }

    private static String joinParts(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append("，");
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    Map<String, Object> toMap() {
        Map<String, Object> root = new LinkedHashMap<String, Object>();
        root.put("v", Integer.valueOf(1));
        root.put("startedAt", Long.valueOf(startedAt));
        root.put("finishedAt", Long.valueOf(finishedAt));
        root.put("plannedCourseCount", Integer.valueOf(plannedCourseCount));
        root.put("confirmedCount", Integer.valueOf(confirmedCount()));
        root.put("catalogFailedCount", Integer.valueOf(catalogFailedCount()));
        root.put("chapterFailedCount", Integer.valueOf(chapterFailedCount()));
        root.put("lockedCount", Integer.valueOf(lockedCount()));
        root.put("issueCount", Integer.valueOf(issueCount()));
        root.put("hasIssues", Boolean.valueOf(hasIssues()));
        root.put("summaryTitle", summaryTitle());
        root.put("summaryMessage", summaryMessage());
        List<Object> arr = new ArrayList<Object>(items.size());
        for (Item it : items) {
            arr.add(it.toMap());
        }
        root.put("items", arr);
        return root;
    }

    String toJson() {
        return MiniJson.stringify(toMap());
    }

    static PlanRunReport fromJson(String json) {
        PlanRunReport r = new PlanRunReport();
        if (json == null || json.trim().isEmpty()) {
            return r;
        }
        try {
            Map<String, Object> root = MiniJson.parseObject(json);
            r.startedAt = Math.max(0L, MiniJson.asLong(root, "startedAt", 0L));
            r.finishedAt = Math.max(0L, MiniJson.asLong(root, "finishedAt", 0L));
            r.plannedCourseCount = (int) Math.max(0L, MiniJson.asLong(root, "plannedCourseCount", 0L));
            List<Object> arr = MiniJson.asList(root, "items");
            for (Object elem : arr) {
                if (!(elem instanceof Map)) continue;
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) elem;
                String status = MiniJson.asString(m, "status", "").trim();
                if (!STATUS_CONFIRMED.equals(status)
                        && !STATUS_CATALOG_FAILED.equals(status)
                        && !STATUS_CHAPTER_FAILED.equals(status)
                        && !STATUS_LOCKED.equals(status)) {
                    continue;
                }
                Item it = new Item();
                it.courseKey = MiniJson.asString(m, "courseKey", "").trim();
                it.courseTitle = MiniJson.asString(m, "courseTitle", "").trim();
                it.chapterId = MiniJson.asString(m, "chapterId", "").trim();
                it.chapterTitle = MiniJson.asString(m, "chapterTitle", "").trim();
                it.status = status;
                it.reason = trimLen(MiniJson.asString(m, "reason", "").trim(), 160);
                it.timestamp = Math.max(0L, MiniJson.asLong(m, "timestamp", 0L));
                if (r.items.size() >= MAX_ENTRIES) {
                    r.items.remove(0);
                }
                r.items.add(it);
            }
        } catch (Throwable ignored) {
            return new PlanRunReport();
        }
        return r;
    }

    private static String nonNull(String s) {
        return s == null ? "" : s;
    }

    private static String trimLen(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
