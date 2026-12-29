package com.whale.studyhelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 两级课程/章节学习计划状态机（纯 Java，基于 MiniJson 序列化，支持桌面 JVM 单测）。
 */
final class StudyPlanManager {
    static final String MODE_ALL_PENDING = "ALL_PENDING";
    static final String MODE_CUSTOM = "CUSTOM";

    enum UnlockState {
        NEXT_CHAPTER,
        ALL_FINISHED,
        STILL_LOCKED
    }

    static final class UnlockOutcome {
        final UnlockState state;
        final ChaoxingModels.Chapter nextChapter;

        UnlockOutcome(UnlockState state, ChaoxingModels.Chapter nextChapter) {
            this.state = state;
            this.nextChapter = nextChapter;
        }
    }

    static final class CourseSelection {
        String courseKey = "";
        String title = "";
        String teacher = "";
        String courseId = "";
        String clazzId = "";
        String cpi = "";
        String entryHref = "";
        String selectionMode = MODE_ALL_PENDING;
        List<String> selectedChapterIds = new ArrayList<String>();
        List<String> completedChapterIds = new ArrayList<String>();
        boolean sequentialUnlock = false;

        Set<String> selectedChapterIdSet() {
            return Collections.unmodifiableSet(new LinkedHashSet<String>(selectedChapterIds));
        }

        Set<String> completedChapterIdSet() {
            return Collections.unmodifiableSet(new LinkedHashSet<String>(completedChapterIds));
        }
    }

    private final List<CourseSelection> items = new ArrayList<CourseSelection>();
    private int currentIndex = 0;

    boolean isSelected(String courseKey) {
        return get(courseKey) != null;
    }

    CourseSelection get(String courseKey) {
        int idx = indexOf(courseKey);
        return idx >= 0 ? items.get(idx) : null;
    }

    List<CourseSelection> items() {
        return Collections.unmodifiableList(new ArrayList<CourseSelection>(items));
    }

    int size() {
        return items.size();
    }

    boolean isEmpty() {
        return items.isEmpty();
    }

    int currentIndex() {
        return currentIndex;
    }

    void setCurrentIndex(int idx) {
        if (idx < 0) {
            currentIndex = 0;
        } else if (idx > items.size()) {
            currentIndex = items.size();
        } else {
            currentIndex = idx;
        }
    }

    CourseSelection current() {
        if (currentIndex < 0 || currentIndex >= items.size()) {
            return null;
        }
        return items.get(currentIndex);
    }

    CourseSelection advanceNext() {
        if (currentIndex < items.size()) {
            currentIndex++;
        }
        return current();
    }

    void resetCursor() {
        currentIndex = 0;
    }

    /** 重置计划游标并清空所有课程的已完成章节断点（用于整套计划跑完或用户选择从头开始时的复位）。 */
    void resetAllProgress() {
        currentIndex = 0;
        for (CourseSelection sel : items) {
            sel.completedChapterIds.clear();
        }
    }

    /** 是否已存在未跑完的续学进度（游标已离开首门课，或存在已完成的章节断点）。 */
    boolean hasStartedProgress() {
        if (items.isEmpty()) {
            return false;
        }
        if (currentIndex > 0 && currentIndex < items.size()) {
            return true;
        }
        for (CourseSelection sel : items) {
            if (sel != null && !sel.completedChapterIds.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** 记录某课程下已完成的章节 ID（用于 CUSTOM 模式异常重启后的断点去重）。 */
    boolean markChapterCompleted(String courseKey, String chapterId) {
        if (isBlank(courseKey) || isBlank(chapterId)) {
            return false;
        }
        CourseSelection sel = get(courseKey);
        if (sel == null) {
            return false;
        }
        String cid = chapterId.trim();
        if (sel.completedChapterIds.contains(cid)) {
            return false;
        }
        sel.completedChapterIds.add(cid);
        return true;
    }

    void clearAll() {
        items.clear();
        currentIndex = 0;
    }

    boolean toggleCourseSelect(ChaoxingModels.Course c) {
        if (!isValidCourse(c)) {
            return false;
        }
        String key = c.key();
        int idx = indexOf(key);
        if (idx >= 0) {
            removeAt(idx);
            return false;
        }
        items.add(fromCourse(c, MODE_ALL_PENDING, false));
        return true;
    }

    boolean toggleChapterSelect(ChaoxingModels.Course c, String chapterId, List<ChaoxingModels.Chapter> allChapters) {
        if (!isValidCourse(c) || isBlank(chapterId)) {
            return false;
        }
        String cid = chapterId.trim();
        if (isChapterLocked(cid, allChapters)) {
            return false;
        }
        String key = c.key();
        CourseSelection sel = get(key);
        if (sel == null) {
            sel = fromCourse(c, MODE_CUSTOM, false);
            sel.selectedChapterIds.add(cid);
            items.add(sel);
            return true;
        }
        copyCourseMeta(sel, c);
        if (!MODE_CUSTOM.equals(sel.selectionMode)) {
            // 从 ALL_PENDING 切换为 CUSTOM 时，先把当前待学章节展开落地再执行单章反转
            sel.selectionMode = MODE_CUSTOM;
            sel.selectedChapterIds.clear();
            sel.selectedChapterIds.addAll(collectPendingIds(allChapters));
        }
        if (sel.selectedChapterIds.contains(cid)) {
            sel.selectedChapterIds.remove(cid);
            if (sel.selectedChapterIds.isEmpty()) {
                clearCourse(key);
            }
            return false;
        }
        sel.selectedChapterIds.add(cid);
        sel.completedChapterIds.remove(cid);
        reorderByCatalog(sel.selectedChapterIds, allChapters);
        return true;
    }

    void selectAllPending(ChaoxingModels.Course c) {
        if (!isValidCourse(c)) {
            return;
        }
        CourseSelection sel = get(c.key());
        if (sel == null) {
            items.add(fromCourse(c, MODE_ALL_PENDING, false));
            return;
        }
        copyCourseMeta(sel, c);
        sel.selectionMode = MODE_ALL_PENDING;
        sel.selectedChapterIds.clear();
    }

    void clearCourse(String courseKey) {
        int idx = indexOf(courseKey);
        if (idx >= 0) {
            removeAt(idx);
        }
    }

    boolean moveOrder(String courseKey, int delta) {
        return moveOrder(courseKey, delta, true);
    }

    /**
     * 调整课程在计划队列中的顺序。
     *
     * @param trackActiveCursor true=运行中/续学态，游标跟随原当前课程移动；
     *                          false=编辑尚未开始的新计划，游标固定保持在队首 0，避免调序后漏掉前置课程。
     */
    boolean moveOrder(String courseKey, int delta, boolean trackActiveCursor) {
        if (delta == 0 || isBlank(courseKey)) {
            return false;
        }
        int idx = indexOf(courseKey);
        if (idx < 0) {
            return false;
        }
        int target = idx + delta;
        if (target < 0 || target >= items.size()) {
            return false;
        }
        CourseSelection active = trackActiveCursor ? current() : null;
        String activeKey = active != null ? active.courseKey : null;
        CourseSelection moved = items.remove(idx);
        items.add(target, moved);
        if (!trackActiveCursor) {
            currentIndex = 0;
        } else if (activeKey != null) {
            int newActiveIdx = indexOf(activeKey);
            if (newActiveIdx >= 0) {
                currentIndex = newActiveIdx;
            }
        }
        return true;
    }

    void toggleSequentialUnlock(ChaoxingModels.Course c, boolean enabled) {
        if (!isValidCourse(c)) {
            return;
        }
        CourseSelection sel = get(c.key());
        if (sel != null) {
            copyCourseMeta(sel, c);
            sel.sequentialUnlock = enabled;
            return;
        }
        if (enabled) {
            items.add(fromCourse(c, MODE_ALL_PENDING, true));
        }
    }

    boolean isSequentialUnlock(String courseKey) {
        CourseSelection sel = get(courseKey);
        return sel != null && sel.sequentialUnlock;
    }

    String checkStateFor(String courseKey, List<ChaoxingModels.Chapter> cachedChapters) {
        CourseSelection sel = get(courseKey);
        if (sel == null) {
            return "none";
        }
        if (MODE_ALL_PENDING.equals(sel.selectionMode)) {
            return "all";
        }
        if (cachedChapters != null && !cachedChapters.isEmpty()) {
            Set<String> pending = collectPendingIds(cachedChapters);
            if (sel.selectedChapterIdSet().equals(pending)) {
                return "all";
            }
        }
        return "partial";
    }

    int selectedChapterCountFor(String courseKey, List<ChaoxingModels.Chapter> cachedChapters) {
        CourseSelection sel = get(courseKey);
        if (sel == null) {
            return 0;
        }
        if (MODE_ALL_PENDING.equals(sel.selectionMode)) {
            if (cachedChapters == null) {
                return -1;
            }
            return collectPendingIds(cachedChapters).size();
        }
        return sel.selectedChapterIds.size();
    }

    /** 统计该课程目录中当前待学（未完成且未锁定）的章节数；目录未加载时返回 -1。 */
    static int pendingChapterCount(List<ChaoxingModels.Chapter> cachedChapters) {
        if (cachedChapters == null) {
            return -1;
        }
        return collectPendingIds(cachedChapters).size();
    }

    /**
     * “隐藏结课”筛选判定：仅隐藏目录有效且非空、未被选中、无未解锁章节且全部章节均确认完成的课程。
     * 未加载、空目录、仍有未完成或未解锁章节的课程一律保留显示。
     */
    static boolean isCourseFinishedForFilter(boolean selected, List<ChaoxingModels.Chapter> cachedChapters) {
        if (selected || cachedChapters == null || cachedChapters.isEmpty()) {
            return false;
        }
        int validCount = 0;
        for (ChaoxingModels.Chapter ch : cachedChapters) {
            if (ch == null) continue;
            validCount++;
            if (!ch.finished || ch.unlock) {
                return false;
            }
        }
        return validCount > 0;
    }

    static UnlockOutcome evaluateUnlockRefresh(List<ChaoxingModels.Chapter> refreshedChapters, String justFinishedChapterId) {
        if (refreshedChapters == null || refreshedChapters.isEmpty()) {
            return new UnlockOutcome(UnlockState.ALL_FINISHED, null);
        }
        boolean hasLockedOrRemaining = false;
        for (ChaoxingModels.Chapter ch : refreshedChapters) {
            if (ch == null) {
                continue;
            }
            boolean isJustFinished = justFinishedChapterId != null && justFinishedChapterId.equals(ch.id);
            if (!ch.finished && !ch.unlock && !isJustFinished) {
                return new UnlockOutcome(UnlockState.NEXT_CHAPTER, ch);
            }
            if (ch.unlock || (!ch.finished && !isJustFinished)) {
                hasLockedOrRemaining = true;
            }
        }
        return new UnlockOutcome(
                hasLockedOrRemaining ? UnlockState.STILL_LOCKED : UnlockState.ALL_FINISHED,
                null
        );
    }

    String toJson() {
        Map<String, Object> root = new LinkedHashMap<String, Object>();
        root.put("v", Integer.valueOf(1));
        root.put("currentIndex", Integer.valueOf(currentIndex));
        List<Object> arr = new ArrayList<Object>(items.size());
        for (CourseSelection sel : items) {
            Map<String, Object> obj = new LinkedHashMap<String, Object>();
            obj.put("courseKey", nonNull(sel.courseKey));
            obj.put("title", nonNull(sel.title));
            obj.put("teacher", nonNull(sel.teacher));
            obj.put("courseId", nonNull(sel.courseId));
            obj.put("clazzId", nonNull(sel.clazzId));
            obj.put("cpi", nonNull(sel.cpi));
            obj.put("entryHref", nonNull(sel.entryHref));
            obj.put("selectionMode", MODE_CUSTOM.equals(sel.selectionMode) ? MODE_CUSTOM : MODE_ALL_PENDING);
            obj.put("selectedChapterIds", MODE_CUSTOM.equals(sel.selectionMode)
                    ? new ArrayList<String>(sel.selectedChapterIds)
                    : Collections.<String>emptyList());
            if (!sel.completedChapterIds.isEmpty()) {
                obj.put("completedChapterIds", new ArrayList<String>(sel.completedChapterIds));
            }
            obj.put("sequentialUnlock", Boolean.valueOf(sel.sequentialUnlock));
            arr.add(obj);
        }
        root.put("items", arr);
        return MiniJson.stringify(root);
    }

    static StudyPlanManager fromJson(String json) {
        StudyPlanManager plan = new StudyPlanManager();
        if (isBlank(json)) {
            return plan;
        }
        try {
            Map<String, Object> root = MiniJson.parseObject(json);
            List<Object> arr = MiniJson.asList(root, "items");
            Set<String> seenKeys = new LinkedHashSet<String>();
            for (Object elem : arr) {
                if (!(elem instanceof Map)) {
                    continue;
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) elem;
                String courseId = MiniJson.asString(m, "courseId", "").trim();
                String clazzId = MiniJson.asString(m, "clazzId", "").trim();
                String courseKey = MiniJson.asString(m, "courseKey", "").trim();
                if (courseKey.isEmpty() && !courseId.isEmpty() && !clazzId.isEmpty()) {
                    courseKey = courseId + "|" + clazzId;
                }
                if (courseKey.isEmpty() || seenKeys.contains(courseKey)) {
                    continue;
                }
                CourseSelection sel = new CourseSelection();
                sel.courseKey = courseKey;
                sel.courseId = courseId;
                sel.clazzId = clazzId;
                sel.title = MiniJson.asString(m, "title", "");
                sel.teacher = MiniJson.asString(m, "teacher", "");
                sel.cpi = MiniJson.asString(m, "cpi", "");
                sel.entryHref = MiniJson.asString(m, "entryHref", "");
                String mode = MiniJson.asString(m, "selectionMode", MODE_ALL_PENDING);
                sel.selectionMode = MODE_CUSTOM.equals(mode) ? MODE_CUSTOM : MODE_ALL_PENDING;
                sel.sequentialUnlock = MiniJson.asBool(m, "sequentialUnlock", false);

                if (MODE_CUSTOM.equals(sel.selectionMode)) {
                    Set<String> dedupIds = new LinkedHashSet<String>();
                    for (Object idObj : MiniJson.asList(m, "selectedChapterIds")) {
                        if (idObj instanceof String) {
                            String id = ((String) idObj).trim();
                            if (!id.isEmpty()) {
                                dedupIds.add(id);
                            }
                        }
                    }
                    if (dedupIds.isEmpty()) {
                        continue;
                    }
                    sel.selectedChapterIds.addAll(dedupIds);
                }

                Set<String> dedupCompleted = new LinkedHashSet<String>();
                for (Object idObj : MiniJson.asList(m, "completedChapterIds")) {
                    if (idObj instanceof String) {
                        String id = ((String) idObj).trim();
                        if (!id.isEmpty()) {
                            dedupCompleted.add(id);
                        }
                    }
                }
                if (!dedupCompleted.isEmpty()) {
                    sel.completedChapterIds.addAll(dedupCompleted);
                }

                seenKeys.add(courseKey);
                plan.items.add(sel);
            }
            int idx = (int) MiniJson.asLong(root, "currentIndex", 0L);
            plan.setCurrentIndex(idx);
        } catch (Throwable ignored) {
            return new StudyPlanManager();
        }
        return plan;
    }

    private int indexOf(String courseKey) {
        if (isBlank(courseKey)) {
            return -1;
        }
        for (int i = 0; i < items.size(); i++) {
            if (courseKey.equals(items.get(i).courseKey)) {
                return i;
            }
        }
        return -1;
    }

    private void removeAt(int idx) {
        items.remove(idx);
        if (items.isEmpty()) {
            currentIndex = 0;
            return;
        }
        if (idx < currentIndex) {
            currentIndex--;
        }
        if (currentIndex > items.size()) {
            currentIndex = items.size();
        } else if (currentIndex < 0) {
            currentIndex = 0;
        }
    }

    private static CourseSelection fromCourse(ChaoxingModels.Course c, String mode, boolean sequentialUnlock) {
        CourseSelection sel = new CourseSelection();
        sel.courseKey = c.key();
        sel.selectionMode = mode;
        sel.sequentialUnlock = sequentialUnlock;
        copyCourseMeta(sel, c);
        return sel;
    }

    private static void copyCourseMeta(CourseSelection sel, ChaoxingModels.Course c) {
        sel.courseKey = c.key();
        sel.courseId = nonNull(c.courseId);
        sel.clazzId = nonNull(c.clazzId);
        sel.title = nonNull(c.title);
        sel.teacher = nonNull(c.teacher);
        sel.cpi = nonNull(c.cpi);
        sel.entryHref = nonNull(c.entryHref);
    }

    private static Set<String> collectPendingIds(List<ChaoxingModels.Chapter> chapters) {
        if (chapters == null || chapters.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> pending = new LinkedHashSet<String>();
        for (ChaoxingModels.Chapter ch : chapters) {
            if (ch != null && !ch.finished && !ch.unlock && !isBlank(ch.id)) {
                pending.add(ch.id);
            }
        }
        return pending;
    }

    private static boolean isChapterLocked(String chapterId, List<ChaoxingModels.Chapter> chapters) {
        if (chapters == null) {
            return false;
        }
        for (ChaoxingModels.Chapter ch : chapters) {
            if (ch != null && chapterId.equals(ch.id)) {
                return ch.unlock;
            }
        }
        return false;
    }

    private static void reorderByCatalog(List<String> ids, List<ChaoxingModels.Chapter> catalog) {
        if (catalog == null || catalog.isEmpty() || ids.size() <= 1) {
            return;
        }
        Set<String> current = new LinkedHashSet<String>(ids);
        List<String> ordered = new ArrayList<String>(current.size());
        for (ChaoxingModels.Chapter ch : catalog) {
            if (ch != null && current.remove(ch.id)) {
                ordered.add(ch.id);
            }
        }
        ordered.addAll(current);
        ids.clear();
        ids.addAll(ordered);
    }

    private static boolean isValidCourse(ChaoxingModels.Course c) {
        return c != null && !isBlank(c.courseId) && !isBlank(c.clazzId);
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static String nonNull(String s) {
        return s == null ? "" : s;
    }
}
