package com.whale.studyhelper;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** ReviewQueueStore 纯 JVM 单元测试（不依赖 Android 运行时桩）。 */
public class ReviewQueueStoreTest {
    private static int passed = 0, failed = 0;

    private static void check(String name, boolean ok) {
        if (ok) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    private static String repeat(String s, int n) {
        StringBuilder sb = new StringBuilder(s.length() * n);
        for (int i = 0; i < n; i++) sb.append(s);
        return sb.toString();
    }

    private static ReviewQueueStore.ReviewItem makeItem(
            String id, String fp, String course, String chapter, String type,
            String stem, List<String> options, String aiAnswer,
            double confidence, String reason, long createdAt) {
        ReviewQueueStore.ReviewItem it = new ReviewQueueStore.ReviewItem();
        it.id = id;
        it.fp = fp;
        it.courseTitle = course;
        it.chapterTitle = chapter;
        it.type = type;
        it.stem = stem;
        it.options = options == null ? new ArrayList<String>() : new ArrayList<String>(options);
        it.aiAnswer = aiAnswer;
        it.confidence = confidence;
        it.reason = reason;
        it.createdAt = createdAt;
        return it;
    }

    private static void deleteRec(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) deleteRec(c);
            }
        }
        f.delete();
    }

    public static void main(String[] args) throws Exception {
        File tmpDir = new File(System.getProperty("java.io.tmpdir"),
                "studywhale_review_queue_test_" + System.nanoTime());
        tmpDir.mkdirs();

        try {
            check("MAX_ITEMS == 300", ReviewQueueStore.MAX_ITEMS == 300);

            File file = new File(tmpDir, "review_queue.json");
            ReviewQueueStore store = new ReviewQueueStore(file);
            check("init empty", store.size() == 0 && store.listAll().isEmpty());

            // 1. 拒绝 null / 空题干
            check("reject null item", !store.addOrUpdate(null));
            check("reject empty stem", !store.addOrUpdate(
                    makeItem("", "fp1", "高数", "第1章", "0", "   ", null, "A", 0.4, "low_confidence", 1000L)));
            check("size still 0", store.size() == 0);

            // 2. 新增（包含主观题）与按 createdAt 降序排列
            ReviewQueueStore.ReviewItem it1 = makeItem("", "fp_single_1", "计算机网络", "第1章 概述", "0",
                    "以下哪个协议工作在传输层？", Arrays.asList("TCP", "IP"), "TCP", 0.55, "low_confidence", 1000L);
            ReviewQueueStore.ReviewItem it2 = makeItem("", "fp_subj_2", "毛概", "第2章", "4",
                    "简述实事求是思想路线的内涵。", null, "主观草稿", 0.30, "subjective_manual", 2000L);
            check("add item 1", store.addOrUpdate(it1));
            check("add item 2 (subjective allowed)", store.addOrUpdate(it2));
            check("size == 2", store.size() == 2);

            List<ReviewQueueStore.ReviewItem> list = store.listAll();
            check("listAll sorted newest createdAt first",
                    list.size() == 2
                            && "fp_subj_2".equals(list.get(0).fp)
                            && "subjective".equals(list.get(0).type)
                            && "fp_single_1".equals(list.get(1).fp)
                            && "single".equals(list.get(1).type));
            String id1 = list.get(1).id;
            check("auto-generated non-empty id", id1 != null && !id1.isEmpty());

            // 3. 按 fp 去重更新（保留原 id，更新答案/置信度/时间）
            ReviewQueueStore.ReviewItem it1Updated = makeItem("", "fp_single_1", "计算机网络", "第1章 概述", "single",
                    "以下哪个协议工作在传输层？", Arrays.asList("TCP", "IP", "UDP"), "TCP/UDP", 0.65, "updated_reason", 3000L);
            check("addOrUpdate dedups by fp", store.addOrUpdate(it1Updated));
            check("size remains 2 after dedup", store.size() == 2);
            List<ReviewQueueStore.ReviewItem> afterDedup = store.listAll();
            check("dedup updated item moved to top with preserved id",
                    id1.equals(afterDedup.get(0).id)
                            && "TCP/UDP".equals(afterDedup.get(0).aiAnswer)
                            && Math.abs(afterDedup.get(0).confidence - 0.65) < 1e-9
                            && afterDedup.get(0).createdAt == 3000L);

            // 空 fp 不互相去重
            check("empty fp item A", store.addOrUpdate(
                    makeItem("", "", "课A", "章A", "3", "空指纹题目A", null, "正确", 0.4, "low", 4000L)));
            check("empty fp item B", store.addOrUpdate(
                    makeItem("", "", "课A", "章A", "3", "空指纹题目B", null, "错误", 0.4, "low", 5000L)));
            check("empty fp items not collapsed", store.size() == 4);

            // 4. toListJson 校验
            String listJson = store.toListJson();
            Object parsed = MiniJson.parse(listJson);
            check("toListJson returns JSON array of size 4", parsed instanceof List && ((List<?>) parsed).size() == 4);
            @SuppressWarnings("unchecked")
            Map<String, Object> firstObj = (Map<String, Object>) ((List<?>) parsed).get(0);
            check("toListJson first item is newest with expected keys",
                    "空指纹题目B".equals(MiniJson.asString(firstObj, "stem", ""))
                            && firstObj.containsKey("id")
                            && firstObj.containsKey("fp")
                            && firstObj.containsKey("courseTitle")
                            && firstObj.containsKey("chapterTitle")
                            && firstObj.containsKey("type")
                            && firstObj.containsKey("options")
                            && firstObj.containsKey("aiAnswer")
                            && firstObj.containsKey("confidence")
                            && firstObj.containsKey("reason")
                            && firstObj.containsKey("createdAt"));

            // 5. 超长字段截断保护
            List<String> manyOpts = new ArrayList<String>();
            for (int i = 0; i < 25; i++) manyOpts.add(repeat("o", 400));
            ReviewQueueStore.ReviewItem huge = makeItem("", "fp_huge", repeat("课", 300), repeat("章", 300),
                    "0", repeat("题", 700), manyOpts, repeat("答", 1500), 1.8, repeat("原", 300), 6000L);
            check("addOrUpdate truncates oversized fields", store.addOrUpdate(huge));
            ReviewQueueStore.ReviewItem top = store.listAll().get(0);
            check("huge fields clamped safely",
                    top.stem.length() == QuizCacheStore.MAX_STEM_LEN
                            && top.options.size() == QuizCacheStore.MAX_OPTIONS
                            && top.options.get(0).length() == QuizCacheStore.MAX_OPTION_LEN
                            && top.courseTitle.length() <= 200
                            && top.chapterTitle.length() <= 200
                            && top.aiAnswer.length() <= 1000
                            && top.reason.length() <= 200
                            && Math.abs(top.confidence - 1.0) < 1e-9);

            // 6. 原子持久化重载与 resolve / clear
            File tmpResidual = new File(tmpDir, "review_queue.json.tmp");
            check("no .tmp residual", !tmpResidual.exists() && file.exists());

            ReviewQueueStore reloaded = new ReviewQueueStore(file);
            check("reloaded size matches", reloaded.size() == store.size());
            check("resolve existing id -> true", reloaded.resolve(id1));
            check("resolve same id again -> false", !reloaded.resolve(id1));
            check("resolve persisted", new ReviewQueueStore(file).size() == store.size() - 1);

            reloaded.clear();
            check("clear empties store", reloaded.size() == 0);
            check("clear persisted", new ReviewQueueStore(file).size() == 0);

            // 损坏文件容错
            File corruptFile = new File(tmpDir, "corrupt_review.json");
            FileOutputStream fos = new FileOutputStream(corruptFile);
            try {
                fos.write("[[not valid".getBytes(StandardCharsets.UTF_8));
            } finally {
                fos.close();
            }
            check("corrupt file tolerated as empty", new ReviewQueueStore(corruptFile).size() == 0);

            // 7. FIFO 容量上限（300 条）：写入 305 条，最旧的 5 条被淘汰
            File capFile = new File(tmpDir, "review_cap.json");
            ReviewQueueStore capStore = new ReviewQueueStore(capFile);
            for (int i = 1; i <= 305; i++) {
                capStore.addOrUpdate(makeItem("", "fp_" + i, "课程", "章节", "0",
                        "题干 #" + i, null, "答案", 0.5, "low", 1000L + i));
            }
            check("FIFO cap enforced at 300", capStore.size() == ReviewQueueStore.MAX_ITEMS);
            List<ReviewQueueStore.ReviewItem> capList = capStore.listAll();
            check("newest is #305 and oldest kept is #6",
                    "fp_305".equals(capList.get(0).fp)
                            && "fp_6".equals(capList.get(capList.size() - 1).fp));

            // 重载验证 300 条完整恢复
            ReviewQueueStore capReloaded = new ReviewQueueStore(capFile);
            check("reloaded FIFO cap == 300", capReloaded.size() == 300);

            // 8. v3.1.2 #04 & #08：主观题个人笔记持久化找回 + 150 条全量检索、按题型筛选与分页
            File extFile = new File(tmpDir, "review_ext.json");
            ReviewQueueStore extStore = new ReviewQueueStore(extFile);
            for (int i = 1; i <= 150; i++) {
                boolean subj = (i % 3 == 0);
                extStore.addOrUpdate(makeItem("", "efp_" + i,
                        subj ? "近代史" : "计算机网络",
                        "第" + i + "章",
                        subj ? "4" : "0",
                        "第" + i + "题：示例题干" + (i == 1 ? "早期唯一关键词ALPHA" : ""),
                        null,
                        "AI答案" + i,
                        0.4,
                        subj ? "subjective" : "low_confidence",
                        5000L + i));
            }
            // 默认分页 30 条，总数 150
            ReviewQueueStore.QueryResult page30 = extStore.query("", "all", 30);
            check("150 items page30 shows 30 of 150",
                    page30.totalAll == 150 && page30.totalMatched == 150 && page30.items.size() == 30);
            // 直接搜最早第 1 条（位于 120 条之后）必须命中！
            ReviewQueueStore.QueryResult foundOldest = extStore.query("早期唯一关键词ALPHA", "all", 30);
            check("search finds earliest item beyond 120",
                    foundOldest.totalAll == 150
                            && foundOldest.totalMatched == 1
                            && foundOldest.items.size() == 1
                            && "efp_1".equals(foundOldest.items.get(0).fp));
            // 按题型筛选：50 主观 + 100 客观
            ReviewQueueStore.QueryResult onlySubj = extStore.query("", "subjective", 300);
            ReviewQueueStore.QueryResult onlyObj = extStore.query("", "objective", 300);
            check("typeFilter splits 50 subjective & 100 objective",
                    onlySubj.totalMatched == 50 && onlyObj.totalMatched == 100);
            // 保存主观题个人笔记并重启找回原文
            String subjId = onlySubj.items.get(0).id;
            check("updateNote persists personal note", extStore.updateNote(subjId, "这是我手工修订的主观题笔记原文"));
            ReviewQueueStore extReloaded = new ReviewQueueStore(extFile);
            ReviewQueueStore.ReviewItem noteItem = extReloaded.getById(subjId);
            check("reloaded personal note matches verbatim",
                    noteItem != null && "这是我手工修订的主观题笔记原文".equals(noteItem.userNote));
            // 按固定 ID 处理最早一题后，总数为 149 且不重不漏
            String oldestId = foundOldest.items.get(0).id;
            check("resolve oldest item reduces total to 149",
                    extReloaded.resolve(oldestId) && extReloaded.size() == 149 && extReloaded.getById(oldestId) == null);

            System.out.println("RESULT passed=" + passed + " failed=" + failed);
            if (failed > 0) System.exit(1);
        } finally {
            deleteRec(tmpDir);
        }
    }
}
