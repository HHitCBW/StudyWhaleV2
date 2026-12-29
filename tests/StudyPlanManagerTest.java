package com.whale.studyhelper;

import android.content.Context;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** StudyPlanManager 纯 JVM 单元测试（不依赖 Android 运行时桩）。 */
public class StudyPlanManagerTest {
    private static int passed = 0, failed = 0;

    private static void check(String name, boolean ok) {
        if (ok) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    private static ChaoxingModels.Course makeCourse(String id, String clazz, String title) {
        ChaoxingModels.Course c = new ChaoxingModels.Course();
        c.courseId = id;
        c.clazzId = clazz;
        c.cpi = "cpi-" + id;
        c.title = title;
        c.teacher = "教师" + id;
        c.entryHref = "https://mooc1.chaoxing.com/course/" + id;
        return c;
    }

    private static ChaoxingModels.Chapter makeChapter(String id, String title, boolean finished, boolean unlock) {
        ChaoxingModels.Chapter ch = new ChaoxingModels.Chapter();
        ch.id = id;
        ch.title = title;
        ch.finished = finished;
        ch.unlock = unlock;
        return ch;
    }

    public static void main(String[] args) throws Exception {
        ChaoxingModels.Course c1 = makeCourse("101", "201", "高等数学");
        ChaoxingModels.Course c2 = makeCourse("102", "202", "大学英语");
        ChaoxingModels.Course c3 = makeCourse("103", "203", "数据结构");

        // catalog: 1001(done), 1002(pending), 1003(locked), 1004(pending)
        List<ChaoxingModels.Chapter> catalog = Arrays.asList(
                makeChapter("1001", "1.1 已完成", true, false),
                makeChapter("1002", "1.2 待学一", false, false),
                makeChapter("1003", "1.3 未解锁", false, true),
                makeChapter("1004", "1.4 待学二", false, false)
        );

        // 1. 初始空状态与 toggleCourseSelect on/off
        StudyPlanManager plan = new StudyPlanManager();
        check("init empty", plan.isEmpty() && plan.size() == 0 && plan.current() == null && plan.currentIndex() == 0);
        check("init not selected", !plan.isSelected(c1.key()) && plan.get(c1.key()) == null);
        check("toggle null course -> false", !plan.toggleCourseSelect(null));

        ChaoxingModels.Course invalidCourse = new ChaoxingModels.Course();
        invalidCourse.courseId = "999";
        check("toggle invalid course missing clazzId -> false", !plan.toggleCourseSelect(invalidCourse));

        check("toggleCourseSelect on -> true", plan.toggleCourseSelect(c1));
        check("selected after toggle on", plan.isSelected(c1.key()) && plan.size() == 1 && !plan.isEmpty());
        StudyPlanManager.CourseSelection s1 = plan.get(c1.key());
        check("new selection is ALL_PENDING & sequential false",
                s1 != null
                        && StudyPlanManager.MODE_ALL_PENDING.equals(s1.selectionMode)
                        && !s1.sequentialUnlock
                        && "高等数学".equals(s1.title)
                        && "教师101".equals(s1.teacher)
                        && "101".equals(s1.courseId)
                        && "201".equals(s1.clazzId)
                        && "cpi-101".equals(s1.cpi));
        check("toggleCourseSelect off -> false", !plan.toggleCourseSelect(c1));
        check("unselected after toggle off", !plan.isSelected(c1.key()) && plan.isEmpty());

        // 2. 删除课程时 currentIndex 对齐
        plan.toggleCourseSelect(c1);
        plan.toggleCourseSelect(c2);
        plan.toggleCourseSelect(c3);
        plan.setCurrentIndex(2); // 指向 c3
        check("current is c3", plan.current() != null && c3.key().equals(plan.current().courseKey));
        check("toggle c1 off shifts currentIndex down", !plan.toggleCourseSelect(c1));
        check("currentIndex shifted to 1, still c3",
                plan.currentIndex() == 1 && plan.current() != null && c3.key().equals(plan.current().courseKey));
        plan.clearCourse(c3.key()); // 移除当前末尾元素
        check("clear current last -> size 1, current null",
                plan.size() == 1 && plan.currentIndex() == 1 && plan.current() == null);
        plan.clearAll();
        check("clearAll resets", plan.isEmpty() && plan.currentIndex() == 0);

        // 3. toggleChapterSelect：未选中课程直接点章节 -> CUSTOM
        check("toggleChapterSelect empty id ignored", !plan.toggleChapterSelect(c1, "", catalog));
        check("toggleChapterSelect null id ignored", !plan.toggleChapterSelect(c1, null, catalog));
        check("toggleChapterSelect locked ignored", !plan.toggleChapterSelect(c1, "1003", catalog) && !plan.isSelected(c1.key()));
        check("toggleChapterSelect on unselected adds CUSTOM",
                plan.toggleChapterSelect(c1, "1001", catalog) && plan.isSelected(c1.key()));
        StudyPlanManager.CourseSelection cs1 = plan.get(c1.key());
        check("mode is CUSTOM with [1001]",
                cs1 != null
                        && StudyPlanManager.MODE_CUSTOM.equals(cs1.selectionMode)
                        && Arrays.asList("1001").equals(cs1.selectedChapterIds));

        // 4. toggleChapterSelect 在 CUSTOM 中保持目录顺序，并支持取消最后一个移除课程
        check("toggleChapterSelect adds 1004", plan.toggleChapterSelect(c1, "1004", catalog));
        check("toggleChapterSelect adds 1002 keeps catalog order", plan.toggleChapterSelect(c1, "1002", catalog));
        check("custom order matches catalog [1001, 1002, 1004]",
                Arrays.asList("1001", "1002", "1004").equals(plan.get(c1.key()).selectedChapterIds));
        check("uncheck 1002 -> false", !plan.toggleChapterSelect(c1, "1002", catalog));
        check("uncheck 1001 -> false", !plan.toggleChapterSelect(c1, "1001", catalog));
        check("uncheck last 1004 -> false & removes course",
                !plan.toggleChapterSelect(c1, "1004", catalog) && !plan.isSelected(c1.key()));

        // 5. toggleChapterSelect 从 ALL_PENDING 展开再反选
        plan.toggleCourseSelect(c1);
        check("ALL_PENDING checkStateFor == all (null chapters)",
                "all".equals(plan.checkStateFor(c1.key(), null)));
        check("ALL_PENDING selectedChapterCountFor == -1 when null",
                plan.selectedChapterCountFor(c1.key(), null) == -1);
        check("ALL_PENDING selectedChapterCountFor == 0 when empty list",
                plan.selectedChapterCountFor(c1.key(), Collections.<ChaoxingModels.Chapter>emptyList()) == 0);
        check("ALL_PENDING selectedChapterCountFor == 2 with catalog",
                plan.selectedChapterCountFor(c1.key(), catalog) == 2);
        check("ALL_PENDING ignores locked chapter without switching mode",
                !plan.toggleChapterSelect(c1, "1003", catalog)
                        && StudyPlanManager.MODE_ALL_PENDING.equals(plan.get(c1.key()).selectionMode));

        // 从 ALL_PENDING 点击已完成章 1001 -> 展开 [1002, 1004] 并加入 1001 => [1001, 1002, 1004]
        check("toggleChapterSelect from ALL_PENDING adds finished chapter for rewatch",
                plan.toggleChapterSelect(c1, "1001", catalog));
        check("ALL_PENDING + finished -> CUSTOM [1001, 1002, 1004]",
                StudyPlanManager.MODE_CUSTOM.equals(plan.get(c1.key()).selectionMode)
                        && Arrays.asList("1001", "1002", "1004").equals(plan.get(c1.key()).selectedChapterIds));

        // 反选回来先还原 ALL_PENDING，再测反选 pending 1002 -> 展开为 [1002, 1004] 再移除 1002 => CUSTOM [1004]
        plan.selectAllPending(c1);
        check("toggleChapterSelect from ALL_PENDING unchecks 1002",
                !plan.toggleChapterSelect(c1, "1002", catalog));
        check("switched to CUSTOM [1004]",
                StudyPlanManager.MODE_CUSTOM.equals(plan.get(c1.key()).selectionMode)
                        && Arrays.asList("1004").equals(plan.get(c1.key()).selectedChapterIds));
        check("checkStateFor partial", "partial".equals(plan.checkStateFor(c1.key(), catalog)));
        check("checkStateFor partial when chapters null", "partial".equals(plan.checkStateFor(c1.key(), null)));
        check("selectedChapterCountFor CUSTOM == 1", plan.selectedChapterCountFor(c1.key(), null) == 1);

        // 再勾选 1002，此时恰好等于所有 pending (1002, 1004) => checkStateFor == "all"
        check("toggleChapterSelect adds back 1002", plan.toggleChapterSelect(c1, "1002", catalog));
        check("CUSTOM matching exact pending set -> checkStateFor == all",
                "all".equals(plan.checkStateFor(c1.key(), catalog)));
        Set<String> idSet = plan.get(c1.key()).selectedChapterIdSet();
        check("selectedChapterIdSet matches", idSet.equals(new HashSet<String>(Arrays.asList("1002", "1004"))));

        // selectAllPending 重置回 ALL_PENDING 并保留 sequentialUnlock
        plan.toggleSequentialUnlock(c1, true);
        plan.selectAllPending(c1);
        check("selectAllPending clears custom ids & keeps sequentialUnlock",
                StudyPlanManager.MODE_ALL_PENDING.equals(plan.get(c1.key()).selectionMode)
                        && plan.get(c1.key()).selectedChapterIds.isEmpty()
                        && plan.isSequentialUnlock(c1.key()));

        // checkStateFor / selectedChapterCountFor 未选中课程
        check("unselected checkStateFor == none", "none".equals(plan.checkStateFor(c2.key(), catalog)));
        check("unselected count == 0", plan.selectedChapterCountFor(c2.key(), catalog) == 0);

        // 6. moveOrder 与游标跟踪
        plan.clearAll();
        plan.toggleCourseSelect(c1);
        plan.toggleCourseSelect(c2);
        plan.toggleCourseSelect(c3);
        plan.setCurrentIndex(1); // active = c2
        check("moveOrder out of bounds top -> false", !plan.moveOrder(c1.key(), -1));
        check("moveOrder out of bounds bottom -> false", !plan.moveOrder(c3.key(), 1));
        check("moveOrder delta 0 -> false", !plan.moveOrder(c2.key(), 0));
        check("moveOrder missing key -> false", !plan.moveOrder("no|such", 1));

        check("moveOrder c2 up by -1 -> true", plan.moveOrder(c2.key(), -1));
        check("order is [c2, c1, c3]",
                c2.key().equals(plan.items().get(0).courseKey)
                        && c1.key().equals(plan.items().get(1).courseKey)
                        && c3.key().equals(plan.items().get(2).courseKey));
        check("currentIndex tracks c2 to 0", plan.currentIndex() == 0 && c2.key().equals(plan.current().courseKey));

        check("moveOrder c2 down by +2 -> true", plan.moveOrder(c2.key(), 2));
        check("order is [c1, c3, c2]",
                c1.key().equals(plan.items().get(0).courseKey)
                        && c3.key().equals(plan.items().get(1).courseKey)
                        && c2.key().equals(plan.items().get(2).courseKey));
        check("currentIndex tracks c2 to 2", plan.currentIndex() == 2 && c2.key().equals(plan.current().courseKey));

        // 7. items() 返回只读视图
        boolean immutableItems = false;
        try {
            plan.items().clear();
        } catch (UnsupportedOperationException expected) {
            immutableItems = true;
        }
        check("items() is unmodifiable", immutableItems);

        // 8. advanceNext / resetCursor
        plan.resetCursor();
        check("resetCursor -> 0", plan.currentIndex() == 0 && c1.key().equals(plan.current().courseKey));
        StudyPlanManager.CourseSelection adv1 = plan.advanceNext();
        check("advanceNext -> c3", adv1 != null && c3.key().equals(adv1.courseKey) && plan.currentIndex() == 1);
        StudyPlanManager.CourseSelection adv2 = plan.advanceNext();
        check("advanceNext -> c2", adv2 != null && c2.key().equals(adv2.courseKey) && plan.currentIndex() == 2);
        StudyPlanManager.CourseSelection advEnd = plan.advanceNext();
        check("advanceNext past end -> null", advEnd == null && plan.current() == null);

        // 9. toggleSequentialUnlock 行为
        plan.clearAll();
        plan.toggleSequentialUnlock(c1, false);
        check("toggleSequentialUnlock(false) on unselected does not add", !plan.isSelected(c1.key()));
        plan.toggleSequentialUnlock(c1, true);
        check("toggleSequentialUnlock(true) on unselected adds in ALL_PENDING",
                plan.isSelected(c1.key())
                        && StudyPlanManager.MODE_ALL_PENDING.equals(plan.get(c1.key()).selectionMode)
                        && plan.isSequentialUnlock(c1.key()));
        plan.toggleChapterSelect(c2, "1001", catalog);
        plan.toggleSequentialUnlock(c2, true);
        check("toggleSequentialUnlock on CUSTOM preserves CUSTOM mode",
                StudyPlanManager.MODE_CUSTOM.equals(plan.get(c2.key()).selectionMode)
                        && plan.isSequentialUnlock(c2.key()));

        // 10. evaluateUnlockRefresh 三种状态与 justFinishedChapterId 忽略
        List<ChaoxingModels.Chapter> gate1 = Arrays.asList(
                makeChapter("1", "已完成1", true, false),
                makeChapter("2", "刚刷完缓存未更新", false, false),
                makeChapter("3", "刚解锁", false, false),
                makeChapter("4", "仍锁定", false, true)
        );
        StudyPlanManager.UnlockOutcome outNext = StudyPlanManager.evaluateUnlockRefresh(gate1, "2");
        check("evaluateUnlockRefresh -> NEXT_CHAPTER 3 (skips justFinished 2)",
                outNext.state == StudyPlanManager.UnlockState.NEXT_CHAPTER
                        && outNext.nextChapter != null
                        && "3".equals(outNext.nextChapter.id));

        List<ChaoxingModels.Chapter> gateLocked = Arrays.asList(
                makeChapter("1", "已完成1", true, false),
                makeChapter("2", "刚刷完缓存未更新", false, false),
                makeChapter("3", "仍锁定", false, true)
        );
        StudyPlanManager.UnlockOutcome outLocked = StudyPlanManager.evaluateUnlockRefresh(gateLocked, "2");
        check("evaluateUnlockRefresh -> STILL_LOCKED",
                outLocked.state == StudyPlanManager.UnlockState.STILL_LOCKED && outLocked.nextChapter == null);

        List<ChaoxingModels.Chapter> gateDone = Arrays.asList(
                makeChapter("1", "已完成1", true, false),
                makeChapter("2", "刚刷完缓存未更新", false, false)
        );
        StudyPlanManager.UnlockOutcome outDone = StudyPlanManager.evaluateUnlockRefresh(gateDone, "2");
        check("evaluateUnlockRefresh -> ALL_FINISHED",
                outDone.state == StudyPlanManager.UnlockState.ALL_FINISHED && outDone.nextChapter == null);
        check("evaluateUnlockRefresh null list -> ALL_FINISHED",
                StudyPlanManager.evaluateUnlockRefresh(null, "1").state == StudyPlanManager.UnlockState.ALL_FINISHED);
        StudyPlanManager.UnlockOutcome outNullId = StudyPlanManager.evaluateUnlockRefresh(gate1, null);
        check("evaluateUnlockRefresh null justFinishedChapterId picks first pending 2",
                outNullId.state == StudyPlanManager.UnlockState.NEXT_CHAPTER
                        && outNullId.nextChapter != null
                        && "2".equals(outNullId.nextChapter.id));

        // 11. toJson / fromJson 往返与损坏 JSON 容错
        plan.setCurrentIndex(1);
        String json = plan.toJson();
        StudyPlanManager restored = StudyPlanManager.fromJson(json);
        check("round-trip size == 2", restored.size() == 2);
        check("round-trip currentIndex == 1", restored.currentIndex() == 1);
        StudyPlanManager.CourseSelection r1 = restored.get(c1.key());
        StudyPlanManager.CourseSelection r2 = restored.get(c2.key());
        check("round-trip item 1 preserved",
                r1 != null
                        && StudyPlanManager.MODE_ALL_PENDING.equals(r1.selectionMode)
                        && r1.sequentialUnlock
                        && "高等数学".equals(r1.title)
                        && "cpi-101".equals(r1.cpi));
        check("round-trip item 2 preserved",
                r2 != null
                        && StudyPlanManager.MODE_CUSTOM.equals(r2.selectionMode)
                        && r2.sequentialUnlock
                        && Arrays.asList("1001").equals(r2.selectedChapterIds));

        check("fromJson null -> empty", StudyPlanManager.fromJson(null).isEmpty());
        check("fromJson empty -> empty", StudyPlanManager.fromJson("").isEmpty());
        check("fromJson corrupt -> empty", StudyPlanManager.fromJson("{corrupt").isEmpty());
        check("fromJson array -> empty", StudyPlanManager.fromJson("[1,2,3]").isEmpty());
        check("fromJson bad items type -> empty", StudyPlanManager.fromJson("{\"items\":123}").isEmpty());
        StudyPlanManager dedup = StudyPlanManager.fromJson(
                "{\"currentIndex\":99,\"items\":["
                        + "{\"courseId\":\"101\",\"clazzId\":\"201\",\"title\":\"A\",\"selectionMode\":\"ALL_PENDING\"},"
                        + "{\"courseId\":\"101\",\"clazzId\":\"201\",\"title\":\"DUP\",\"selectionMode\":\"ALL_PENDING\"},"
                        + "{\"courseId\":\"102\",\"clazzId\":\"202\",\"selectionMode\":\"CUSTOM\",\"selectedChapterIds\":[]}"
                        + "]}");
        check("fromJson derives key, deduplicates, drops empty CUSTOM, clamps cursor",
                dedup.size() == 1
                        && "A".equals(dedup.get("101|201").title)
                        && dedup.currentIndex() == 1);

        // 12. Prefs 接口存在性与常量检查
        check("Prefs.K_STUDY_PLAN_JSON value", "study_plan_json".equals(Prefs.K_STUDY_PLAN_JSON));
        Method mJson = Prefs.class.getMethod("studyPlanJson", Context.class);
        Method mSaveJson = Prefs.class.getMethod("saveStudyPlanJson", Context.class, String.class);
        Method mPlan = Prefs.class.getMethod("studyPlan", Context.class);
        Method mSavePlan = Prefs.class.getMethod("saveStudyPlan", Context.class, StudyPlanManager.class);
        check("Prefs methods signature",
                mJson.getReturnType() == String.class
                        && mSaveJson.getReturnType() == void.class
                        && mPlan.getReturnType() == StudyPlanManager.class
                        && mSavePlan.getReturnType() == void.class);

        // 13. P09/P12：CUSTOM 模式章节级已完成断点持久化、去重与复位
        List<ChaoxingModels.Chapter> bpChs = Arrays.asList(
                makeChapter("1001", "章节1", false, false),
                makeChapter("1002", "章节2", false, false)
        );
        StudyPlanManager bp = new StudyPlanManager();
        bp.toggleChapterSelect(c2, "1001", bpChs);
        bp.toggleChapterSelect(c2, "1002", bpChs);
        check("markChapterCompleted adds 1001", bp.markChapterCompleted(c2.key(), "1001"));
        check("markChapterCompleted deduplicates 1001", !bp.markChapterCompleted(c2.key(), "1001"));
        StudyPlanManager bpRestored = StudyPlanManager.fromJson(bp.toJson());
        StudyPlanManager.CourseSelection bpSel = bpRestored.get(c2.key());
        check("completedChapterIds round-trip preserved",
                bpSel != null && Arrays.asList("1001").equals(bpSel.completedChapterIds));
        // 重新勾选已完成章节时允许再次学习（移除 completed 标记）
        bpRestored.toggleChapterSelect(c2, "1001", bpChs); // 取消勾选
        bpRestored.toggleChapterSelect(c2, "1001", bpChs); // 重新勾选
        check("re-selecting chapter clears its completed mark",
                !bpRestored.get(c2.key()).completedChapterIdSet().contains("1001"));
        bpRestored.markChapterCompleted(c2.key(), "1002");
        bpRestored.resetAllProgress();
        check("resetAllProgress clears cursor and all completedChapterIds",
                bpRestored.currentIndex() == 0 && bpRestored.get(c2.key()).completedChapterIds.isEmpty());

        // 14. v3.1.2 #02：新计划调序从队首 B->A->C 走完不漏 B；续学调序保留当前进度不重做已完成项
        StudyPlanManager fresh = new StudyPlanManager();
        fresh.toggleCourseSelect(c1); // A
        fresh.toggleCourseSelect(c2); // B
        fresh.toggleCourseSelect(c3); // C
        check("fresh plan hasStartedProgress == false", !fresh.hasStartedProgress());
        check("fresh moveOrder B up with trackActiveCursor=false -> true", fresh.moveOrder(c2.key(), -1, false));
        StudyPlanManager freshRestored = StudyPlanManager.fromJson(fresh.toJson());
        check("fresh order saved as B->A->C with cursor at 0",
                freshRestored.currentIndex() == 0
                        && c2.key().equals(freshRestored.current().courseKey));
        java.util.List<String> walked = new java.util.ArrayList<String>();
        while (freshRestored.current() != null) {
            walked.add(freshRestored.current().courseKey);
            freshRestored.advanceNext();
        }
        check("fresh plan walks all three B->A->C without skipping B",
                Arrays.asList(c2.key(), c1.key(), c3.key()).equals(walked));

        // 续学场景：执行到 A (index 1, B 已完成)，调序时 trackActiveCursor=true 保留在 A 不重做 B
        StudyPlanManager resume = StudyPlanManager.fromJson(fresh.toJson());
        resume.advanceNext(); // 现在 currentIndex=1 (A)
        check("resume plan hasStartedProgress == true", resume.hasStartedProgress() && c1.key().equals(resume.current().courseKey));
        check("resume moveOrder C up with trackActiveCursor=true keeps cursor on A",
                resume.moveOrder(c3.key(), -1, true) && c1.key().equals(resume.current().courseKey));

        // 15. v3.1.2 #06：“隐藏结课”判定与 selectedCount 解耦
        List<ChaoxingModels.Chapter> calcCatalog = Arrays.asList(
                makeChapter("2001", "已完成1", true, false),
                makeChapter("2002", "未完成2", false, false)
        );
        List<ChaoxingModels.Chapter> physFinished = Arrays.asList(
                makeChapter("3001", "已完成1", true, false),
                makeChapter("3002", "已完成2", true, false)
        );
        List<ChaoxingModels.Chapter> lockedOnly = Arrays.asList(
                makeChapter("4001", "已完成1", true, false),
                makeChapter("4002", "未解锁2", false, true)
        );
        check("unselected course with 1 pending chapter MUST NOT be hidden",
                !StudyPlanManager.isCourseFinishedForFilter(false, calcCatalog)
                        && StudyPlanManager.pendingChapterCount(calcCatalog) == 1);
        check("unselected fully finished course IS hidden",
                StudyPlanManager.isCourseFinishedForFilter(false, physFinished)
                        && StudyPlanManager.pendingChapterCount(physFinished) == 0);
        check("selected fully finished course MUST NOT be hidden",
                !StudyPlanManager.isCourseFinishedForFilter(true, physFinished));
        check("unloaded / empty / locked courses MUST NOT be hidden",
                !StudyPlanManager.isCourseFinishedForFilter(false, null)
                        && StudyPlanManager.pendingChapterCount(null) == -1
                        && !StudyPlanManager.isCourseFinishedForFilter(false, Collections.<ChaoxingModels.Chapter>emptyList())
                        && !StudyPlanManager.isCourseFinishedForFilter(false, lockedOnly));

        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }
}
