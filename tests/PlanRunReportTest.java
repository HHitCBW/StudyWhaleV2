package com.whale.studyhelper;

import java.util.Arrays;
import java.util.List;

/** PlanRunReport 纯 JVM 单元测试：覆盖目录失败、章节失败、闯关受阻与持久化往返。 */
public class PlanRunReportTest {
    private static int passed = 0, failed = 0;

    private static void check(String name, boolean ok) {
        if (ok) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    public static void main(String[] args) {
        // 1. 初始为空
        PlanRunReport empty = new PlanRunReport();
        check("empty report isEmpty", empty.isEmpty() && !empty.hasIssues() && empty.issueCount() == 0);

        // 2. 单门目录读取超时 -> 严禁报“全部学完”，给出“1 门目录读取失败”且可重试
        PlanRunReport catTimeout = new PlanRunReport(1000L, 1);
        catTimeout.recordCourseCatalogFailed("101|201", "高等数学", "SocketTimeoutException", 2000L);
        catTimeout.markFinished(3000L);
        check("catalog timeout hasIssues", catTimeout.hasIssues() && catTimeout.catalogFailedCount() == 1);
        check("catalog timeout never claims all finished",
                !catTimeout.summaryTitle().contains("全部学完")
                        && !catTimeout.summaryTitle().contains("全部完成")
                        && !catTimeout.summaryMessage().contains("全部学完"));
        check("catalog timeout mentions 1 catalog failure",
                catTimeout.summaryMessage().contains("1 门目录读取失败"));
        check("catalog timeout failedCourseKeys == [101|201]",
                Arrays.asList("101|201").equals(catTimeout.failedCourseKeys()));

        // 3. 三节中两节确认、一节加载失败 -> 显示 2 节已确认 + 1 节加载失败
        PlanRunReport mixed = new PlanRunReport(1000L, 1);
        mixed.recordChapterConfirmed("101|201", "高等数学", "c1", "1.1 极限", 1100L);
        mixed.recordChapterConfirmed("101|201", "高等数学", "c2", "1.2 导数", 1200L);
        mixed.recordChapterFailed("101|201", "高等数学", "c3", "1.3 积分", "HTTP 502", 1300L);
        mixed.markFinished(1400L);
        check("mixed counts 2 confirmed + 1 chapter failed",
                mixed.confirmedCount() == 2 && mixed.chapterFailedCount() == 1 && mixed.hasIssues());
        check("mixed summary includes confirmed & failed counts",
                mixed.summaryMessage().contains("2 节已确认")
                        && mixed.summaryMessage().contains("1 节加载失败"));

        // 4. 闯关受阻 -> hasIssues == true 且列出未解锁门数
        PlanRunReport locked = new PlanRunReport(1000L, 2);
        locked.recordChapterConfirmed("101|201", "高等数学", "c1", "1.1 极限", 1100L);
        locked.recordCourseUnlockBlocked("102|202", "大学英语", "重试 3 次后下一节仍未解锁", 1200L);
        locked.markFinished(1300L);
        check("locked report hasIssues", locked.hasIssues() && locked.lockedCount() == 1);
        check("locked summary mentions locked course", locked.summaryMessage().contains("1 门闯关未解锁"));
        check("locked failedCourseKeys == [102|202]",
                Arrays.asList("102|202").equals(locked.failedCourseKeys()));

        // 5. JSON 持久化往返（重开 App 仍能找回失败项和重试课程）
        String json = mixed.toJson();
        PlanRunReport restored = PlanRunReport.fromJson(json);
        check("round-trip timestamps & counts",
                restored.startedAt() == 1000L
                        && restored.finishedAt() == 1400L
                        && restored.plannedCourseCount() == 1
                        && restored.confirmedCount() == 2
                        && restored.chapterFailedCount() == 1
                        && restored.hasIssues());
        List<PlanRunReport.Item> items = restored.items();
        check("round-trip items preserved",
                items.size() == 3
                        && PlanRunReport.STATUS_CHAPTER_FAILED.equals(items.get(2).status)
                        && "HTTP 502".equals(items.get(2).reason));

        // 6. 全部确认成功（无失败项）
        PlanRunReport ok = new PlanRunReport(2000L, 1);
        ok.recordChapterConfirmed("101|201", "高等数学", "c1", "1.1 极限", 2100L);
        ok.markFinished(2200L);
        check("all confirmed has no issues", !ok.hasIssues() && ok.confirmedCount() == 1);
        check("all confirmed advises platform verification", ok.summaryMessage().contains("学习通平台"));

        // 7. 损坏 JSON 容错
        check("corrupt json -> empty", PlanRunReport.fromJson("{bad").isEmpty());
        check("null json -> empty", PlanRunReport.fromJson(null).isEmpty());

        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }
}
