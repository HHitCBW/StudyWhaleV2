package com.whale.studyhelper;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** QuizCacheStore 纯 JVM 单元测试（不依赖 Android 运行时桩）。 */
public class QuizCacheStoreTest {
    private static int passed = 0, failed = 0;

    private static void check(String name, boolean ok) {
        if (ok) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    private static String sha256Hex32(String payload) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(payload.getBytes(StandardCharsets.UTF_8));
        char[] hex = "0123456789abcdef".toCharArray();
        StringBuilder sb = new StringBuilder(32);
        for (int i = 0; i < 16; i++) {
            int b = digest[i] & 0xff;
            sb.append(hex[(b >>> 4) & 0xf]).append(hex[b & 0xf]);
        }
        return sb.toString();
    }

    private static String repeat(String s, int n) {
        StringBuilder sb = new StringBuilder(s.length() * n);
        for (int i = 0; i < n; i++) sb.append(s);
        return sb.toString();
    }

    private static QuizCacheStore.Entry makeEntry(
            String type, String stem, List<String> options, List<String> answer,
            double confidence, long updatedAt, long lastUsedAt) {
        QuizCacheStore.Entry e = new QuizCacheStore.Entry();
        e.type = type;
        e.stem = stem;
        e.options = options == null ? new ArrayList<String>() : new ArrayList<String>(options);
        e.answer = answer == null ? new ArrayList<String>() : new ArrayList<String>(answer);
        e.confidence = confidence;
        e.updatedAt = updatedAt;
        e.lastUsedAt = lastUsedAt;
        return e;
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
                "studywhale_quiz_cache_test_" + System.nanoTime());
        tmpDir.mkdirs();

        try {
            // 1. 常量与类型映射
            check("SCHEMA_VERSION == 1", QuizCacheStore.SCHEMA_VERSION == 1);
            check("MAX_ENTRIES == 5000", QuizCacheStore.MAX_ENTRIES == 5000);
            check("MAX_IMPORT_BYTES == 5MB", QuizCacheStore.MAX_IMPORT_BYTES == 5 * 1024 * 1024);
            check("MAX_STEM_LEN == 500", QuizCacheStore.MAX_STEM_LEN == 500);
            check("MAX_OPTION_LEN == 300", QuizCacheStore.MAX_OPTION_LEN == 300);
            check("MAX_OPTIONS == 20", QuizCacheStore.MAX_OPTIONS == 20);

            check("map 0 -> single", "single".equals(QuizCacheStore.mapQuestionType("0")));
            check("map single -> single", "single".equals(QuizCacheStore.mapQuestionType("single")));
            check("map 1 -> multiple", "multiple".equals(QuizCacheStore.mapQuestionType("1")));
            check("map multiple -> multiple", "multiple".equals(QuizCacheStore.mapQuestionType("MULTIPLE")));
            check("map 2 -> fill", "fill".equals(QuizCacheStore.mapQuestionType("2")));
            check("map fill -> fill", "fill".equals(QuizCacheStore.mapQuestionType("fill")));
            check("map 3 -> judge", "judge".equals(QuizCacheStore.mapQuestionType("3")));
            check("map judge -> judge", "judge".equals(QuizCacheStore.mapQuestionType("judge")));
            check("map 4 -> subjective", "subjective".equals(QuizCacheStore.mapQuestionType("4")));
            check("map 5 -> subjective", "subjective".equals(QuizCacheStore.mapQuestionType("5")));
            check("map 6 -> subjective", "subjective".equals(QuizCacheStore.mapQuestionType("6")));
            check("map 7 -> subjective", "subjective".equals(QuizCacheStore.mapQuestionType("7")));
            check("map 9 -> subjective", "subjective".equals(QuizCacheStore.mapQuestionType("9")));
            check("map subjective -> subjective", "subjective".equals(QuizCacheStore.mapQuestionType("subjective")));
            check("map unknown -> empty", "".equals(QuizCacheStore.mapQuestionType("8")));
            check("map null -> empty", "".equals(QuizCacheStore.mapQuestionType(null)));

            check("cacheable single/multiple/fill/judge",
                    QuizCacheStore.isCacheableType("single")
                            && QuizCacheStore.isCacheableType("multiple")
                            && QuizCacheStore.isCacheableType("fill")
                            && QuizCacheStore.isCacheableType("judge"));
            check("not cacheable subjective/empty/null",
                    !QuizCacheStore.isCacheableType("subjective")
                            && !QuizCacheStore.isCacheableType("")
                            && !QuizCacheStore.isCacheableType(null));

            // 2. toHalfWidth / normalizeText / stripOptionPrefix
            check("toHalfWidth converts full-width space and ASCII",
                    "A B(1)?!".equals(QuizCacheStore.toHalfWidth("Ａ\u3000Ｂ（１）？！")));
            check("toHalfWidth null -> empty", "".equals(QuizCacheStore.toHalfWidth(null)));

            check("normalizeText strips numbering + type + full-width + collapses ws",
                    "java的核心特性(oop)是什么?".equals(
                            QuizCacheStore.normalizeText("  1. 【单选题】   Java的核心特性（ＯＯＰ）是什么？ \t\n ")));
            check("normalizeText strips chained prefixes",
                    "hello world".equals(
                            QuizCacheStore.normalizeText("（多选题） 12、  HELLO\u3000\u3000World")));
            check("normalizeText null -> empty", "".equals(QuizCacheStore.normalizeText(null)));

            check("stripOptionPrefix A.", "苹果".equals(QuizCacheStore.stripOptionPrefix("A. 苹果")));
            check("stripOptionPrefix B、", "香蕉".equals(QuizCacheStore.stripOptionPrefix("B、香蕉")));
            check("stripOptionPrefix C space", "橙子".equals(QuizCacheStore.stripOptionPrefix("C 橙子")));
            check("stripOptionPrefix (D)", "葡萄".equals(QuizCacheStore.stripOptionPrefix("(D) 葡萄")));
            check("stripOptionPrefix (D) tight", "葡萄".equals(QuizCacheStore.stripOptionPrefix("(D)葡萄")));
            check("stripOptionPrefix A)", "西瓜".equals(QuizCacheStore.stripOptionPrefix("A)西瓜")));
            check("stripOptionPrefix full-width Ａ．", "芒果".equals(QuizCacheStore.stripOptionPrefix("Ａ． 芒果")));
            check("stripOptionPrefix preserves word Apple", "Apple".equals(QuizCacheStore.stripOptionPrefix("Apple")));
            check("stripOptionPrefix preserves bare A", "A".equals(QuizCacheStore.stripOptionPrefix("A")));
            check("stripOptionPrefix null -> empty", "".equals(QuizCacheStore.stripOptionPrefix(null)));

            // 3. fingerprint 一致性 + 乱序选项 + 黄金向量输出（供 Task 10 Java/JS SHA-256 一致性校验）
            List<String> v1OptsA = Arrays.asList("B、UDP协议", "A. TCP/IP协议族", "(C) HTTP协议", "D) FTP协议");
            List<String> v1OptsB = Arrays.asList("A. FTP协议", "B、TCP/IP协议族", "C HTTP协议", "(D) UDP协议");
            String v1StemA = "1. 【单选题】 计算机网络的核心协议（TCP/IP）是什么？";
            String v1StemB = "计算机网络的核心协议(tcp/ip)是什么?";
            String fpV1A = QuizCacheStore.fingerprint("0", v1StemA, v1OptsA);
            String fpV1B = QuizCacheStore.fingerprint("single", v1StemB, v1OptsB);
            String expectedV1 = sha256Hex32(
                    "single|计算机网络的核心协议(tcp/ip)是什么?|ftp协议\u001fhttp协议\u001ftcp/ip协议族\u001fudp协议");
            check("V1 shuffled options + prefix + full-width produce identical fp",
                    fpV1A.equals(fpV1B) && fpV1A.equals(expectedV1) && fpV1A.length() == 32);

            List<String> v2Opts = Arrays.asList("C. 网络层", "A、物理层", "B 数据链路层", "D) 传输层");
            String v2Stem = "（多选题）2、以下哪些属于　ＯＳＩ　七层模型？";
            String fpV2 = QuizCacheStore.fingerprint("1", v2Stem, v2Opts);
            String expectedV2 = sha256Hex32(
                    "multiple|以下哪些属于 osi 七层模型?|传输层\u001f数据链路层\u001f物理层\u001f网络层");
            check("V2 multiple golden fp matches", fpV2.equals(expectedV2) && fpV2.length() == 32);

            String v3Stem = "3. [判断题] Java 中的 String 是不可变对象。";
            String fpV3 = QuizCacheStore.fingerprint("3", v3Stem, Arrays.asList("A. 正确", "B. 错误"));
            String fpV3NoOpts = QuizCacheStore.fingerprint("judge", v3Stem, null);
            String expectedV3 = sha256Hex32("judge|java 中的 string 是不可变对象。|");
            check("V3 judge ignores options & matches golden fp",
                    fpV3.equals(fpV3NoOpts) && fpV3.equals(expectedV3));

            String v4Stem = "【填空题】 HTTP 状态码 404 表示____。";
            String fpV4 = QuizCacheStore.fingerprint("2", v4Stem, null);
            String expectedV4 = sha256Hex32("fill|http 状态码 404 表示____。|");
            check("V4 fill golden fp matches", fpV4.equals(expectedV4));

            System.out.println("GOLDEN_VECTOR_1 type=\"0\" stem=\"" + v1StemA + "\" options=" + v1OptsA + " fp=" + fpV1A);
            System.out.println("GOLDEN_VECTOR_2 type=\"1\" stem=\"" + v2Stem + "\" options=" + v2Opts + " fp=" + fpV2);
            System.out.println("GOLDEN_VECTOR_3 type=\"3\" stem=\"" + v3Stem + "\" options=[A. 正确, B. 错误] fp=" + fpV3);
            System.out.println("GOLDEN_VECTOR_4 type=\"2\" stem=\"" + v4Stem + "\" options=null fp=" + fpV4);

            // 4. put / lookup / 前缀剥离 / 主观题拒绝 / 截断
            File cacheFile = new File(tmpDir, "quiz_cache.json");
            QuizCacheStore store = new QuizCacheStore(cacheFile);
            check("empty store size == 0", store.size() == 0);

            // 主观题全部拒绝
            for (String subj : Arrays.asList("4", "5", "6", "7", "9", "subjective", "unknown", "")) {
                QuizCacheStore.Entry bad = makeEntry(subj, "请简述操作系统调度算法", null,
                        Arrays.asList("先来先服务"), 0.95, 1000L, 1000L);
                check("put rejects type " + subj, !store.put(bad));
            }
            check("size still 0 after subjective rejections", store.size() == 0);

            // 空题干、空答案拒绝
            check("put rejects empty stem", !store.put(makeEntry("0", "   ", v1OptsA, Arrays.asList("A. 选项"), 0.9, 1000L, 1000L)));
            check("put rejects empty answer", !store.put(makeEntry("0", "题干", v1OptsA, Collections.<String>emptyList(), 0.9, 1000L, 1000L)));

            // 选择题存入剥离选项和答案前缀
            QuizCacheStore.Entry e1 = makeEntry("0", v1StemA, v1OptsA, Arrays.asList("A. TCP/IP协议族"), 0.85, 1000L, 1000L);
            check("put valid single -> true", store.put(e1));
            check("size == 1", store.size() == 1);

            QuizCacheStore.Entry hit1 = store.lookup(fpV1B);
            check("lookup by shuffled fp hits", hit1 != null);
            check("stored type is semantic single", hit1 != null && "single".equals(hit1.type));
            check("choice answer stripped prefix", hit1 != null && Arrays.asList("TCP/IP协议族").equals(hit1.answer));
            check("choice options stripped prefixes",
                    hit1 != null && Arrays.asList("UDP协议", "TCP/IP协议族", "HTTP协议", "FTP协议").equals(hit1.options));
            check("lookup increments hits to 1", hit1 != null && hit1.hits == 1);

            QuizCacheStore.Entry hit2 = store.lookup(fpV1A);
            check("second lookup increments hits to 2", hit2 != null && hit2.hits == 2);

            // 合并策略：低置信度不覆盖高置信度；高置信度覆盖低置信度；同置信度新时间戳覆盖旧的
            QuizCacheStore.Entry e1Low = makeEntry("single", v1StemB, v1OptsB, Arrays.asList("B、UDP协议"), 0.60, 9999L, 9999L);
            store.put(e1Low);
            check("lower confidence does not overwrite",
                    Arrays.asList("TCP/IP协议族").equals(store.lookup(fpV1A).answer));

            QuizCacheStore.Entry e1High = makeEntry("single", v1StemB, v1OptsB, Arrays.asList("(D) HTTP协议"), 0.95, 500L, 500L);
            check("higher confidence overwrites", store.put(e1High));
            QuizCacheStore.Entry afterHigh = store.lookup(fpV1A);
            check("answer updated to HTTP协议 with confidence 0.95",
                    afterHigh != null && Arrays.asList("HTTP协议").equals(afterHigh.answer)
                            && Math.abs(afterHigh.confidence - 0.95) < 1e-9);

            QuizCacheStore.Entry e1SameConfNewer = makeEntry("single", v1StemB, v1OptsB, Arrays.asList("A) TCP/IP协议族"), 0.95, 2000L, 2000L);
            check("same confidence newer updatedAt overwrites", store.put(e1SameConfNewer));
            check("answer updated by newer timestamp",
                    Arrays.asList("TCP/IP协议族").equals(store.lookup(fpV1A).answer));

            // 截断保护 + put() 在截断 stem 之前计算规范指纹，确保 lookup(fingerprint(rawStem, rawOptions)) 命中
            List<String> tooManyOpts = new ArrayList<String>();
            for (int i = 0; i < 25; i++) {
                tooManyOpts.add("A. " + repeat("x", 350) + i);
            }
            String longRawStem = repeat("题", 600);
            String expectedOversizedFp = QuizCacheStore.fingerprint("1", longRawStem, tooManyOpts);
            QuizCacheStore.Entry oversized = makeEntry("1", longRawStem, tooManyOpts,
                    Arrays.asList("B、" + repeat("答", 350)), 0.9, 3000L, 3000L);
            check("put truncates oversized fields", store.put(oversized));
            QuizCacheStore.Entry hitOversized = store.lookup(expectedOversizedFp);
            check("put computes fp from raw pre-truncated stem so lookup matches", hitOversized != null);
            check("oversized entry truncated to limits",
                    hitOversized != null
                            && hitOversized.stem.length() == QuizCacheStore.MAX_STEM_LEN
                            && hitOversized.options.size() == QuizCacheStore.MAX_OPTIONS
                            && hitOversized.options.get(0).length() == QuizCacheStore.MAX_OPTION_LEN
                            && hitOversized.answer.get(0).length() == QuizCacheStore.MAX_OPTION_LEN);

            // 磁盘重载幂等性回归：英文冠词 "A binary tree" / "C language" 不被二次剥离
            File idempFile = new File(tmpDir, "idemp_reload.json");
            QuizCacheStore idempStore = new QuizCacheStore(idempFile);
            List<String> engOpts = Arrays.asList("A. A binary tree", "B. C language", "C. D flip-flop");
            String engStem = "Which structure has at most two children?";
            String engFp = QuizCacheStore.fingerprint("0", engStem, engOpts);
            check("put English article options -> true",
                    idempStore.put(makeEntry("0", engStem, engOpts, Arrays.asList("A. A binary tree", "B. C language"), 0.92, 1000L, 1000L)));
            QuizCacheStore idempReload1 = new QuizCacheStore(idempFile);
            QuizCacheStore.Entry rEng1 = idempReload1.lookup(engFp);
            check("reload #1 preserves 'A binary tree' and 'C language'",
                    rEng1 != null
                            && Arrays.asList("A binary tree", "C language", "D flip-flop").equals(rEng1.options)
                            && Arrays.asList("A binary tree", "C language").equals(rEng1.answer));
            // lookup 触发再次 persist 后二次 reload + exportJson 仍保持完整
            QuizCacheStore idempReload2 = new QuizCacheStore(idempFile);
            String idempExported = idempReload2.exportJson();
            check("reload #2 & exportJson preserve 'A binary tree' and 'C language'",
                    idempExported.contains("\"A binary tree\"")
                            && idempExported.contains("\"C language\"")
                            && idempExported.contains("\"D flip-flop\""));

            // exportJson -> importJson 往返回归：已剥离选项不被误判伪造 fp，也不二次剥离
            File roundTripImportFile = new File(tmpDir, "idemp_roundtrip_import.json");
            QuizCacheStore roundTripStore = new QuizCacheStore(roundTripImportFile);
            QuizCacheStore.ImportStats stRoundTrip = roundTripStore.importJson(idempExported);
            check("exportJson -> importJson round-trip imports 1 and skips 0",
                    (stRoundTrip.error == null || stRoundTrip.error.isEmpty())
                            && stRoundTrip.imported == 1
                            && stRoundTrip.updated == 0
                            && stRoundTrip.skipped == 0);
            QuizCacheStore.Entry rtHit = roundTripStore.lookup(engFp);
            check("round-trip lookup preserves 'A binary tree', 'C language', 'D flip-flop'",
                    rtHit != null
                            && Arrays.asList("A binary tree", "C language", "D flip-flop").equals(rtHit.options)
                            && Arrays.asList("A binary tree", "C language").equals(rtHit.answer));

            // 5. search / delete / clear / 原子持久化重载
            QuizCacheStore.Entry eJudge = makeEntry("3", v3Stem, null, Arrays.asList("正确"), 0.92, 4000L, 4000L);
            QuizCacheStore.Entry eFill = makeEntry("2", v4Stem, null, Arrays.asList("Not Found"), 0.88, 5000L, 5000L);
            store.put(eJudge);
            store.put(eFill);

            List<QuizCacheStore.Entry> byAnswer = store.search("not found", 10);
            check("search case-insensitive on answer", byAnswer.size() == 1 && "fill".equals(byAnswer.get(0).type));
            List<QuizCacheStore.Entry> allLimited = store.search("", 2);
            check("search empty query respects limit & sorted by lastUsedAt desc",
                    allLimited.size() == 2 && allLimited.get(0).lastUsedAt >= allLimited.get(1).lastUsedAt);

            // 无 .tmp 残留，且重新加载后一致
            File tmpResidual = new File(tmpDir, "quiz_cache.json.tmp");
            check("no .tmp file left after atomic write", !tmpResidual.exists() && cacheFile.exists());

            QuizCacheStore reloaded = new QuizCacheStore(cacheFile);
            check("reloaded size matches", reloaded.size() == store.size());
            check("reloaded lookup works", reloaded.lookup(fpV3) != null && Arrays.asList("正确").equals(reloaded.lookup(fpV3).answer));

            check("delete existing fp -> true", reloaded.delete(fpV3));
            check("delete missing fp -> false", !reloaded.delete("nonexistent"));
            QuizCacheStore reloadedAfterDel = new QuizCacheStore(cacheFile);
            check("delete persisted", reloadedAfterDel.lookup(fpV3) == null);

            reloadedAfterDel.clear();
            check("clear empties store", reloadedAfterDel.size() == 0);
            check("clear persisted", new QuizCacheStore(cacheFile).size() == 0);

            // 损坏文件容错
            File corruptFile = new File(tmpDir, "corrupt.json");
            FileOutputStream fos = new FileOutputStream(corruptFile);
            try {
                fos.write("{corrupt json!!!".getBytes(StandardCharsets.UTF_8));
            } finally {
                fos.close();
            }
            QuizCacheStore corruptStore = new QuizCacheStore(corruptFile);
            check("corrupt file tolerated as empty", corruptStore.size() == 0);

            // 6. LRU 淘汰测试（自定义 cap = 3）
            File lruFile = new File(tmpDir, "lru.json");
            QuizCacheStore lru = new QuizCacheStore(lruFile, 3);
            QuizCacheStore.Entry l1 = makeEntry("3", "LRU 题目一", null, Arrays.asList("正确"), 0.9, 1000L, 1000L);
            QuizCacheStore.Entry l2 = makeEntry("3", "LRU 题目二", null, Arrays.asList("正确"), 0.9, 2000L, 2000L);
            QuizCacheStore.Entry l3 = makeEntry("3", "LRU 题目三", null, Arrays.asList("正确"), 0.9, 3000L, 3000L);
            QuizCacheStore.Entry l4 = makeEntry("3", "LRU 题目四", null, Arrays.asList("正确"), 0.9, 4000L, 4000L);
            lru.put(l1);
            lru.put(l2);
            lru.put(l3);
            String fpL1 = QuizCacheStore.fingerprint("judge", "LRU 题目一", null);
            String fpL2 = QuizCacheStore.fingerprint("judge", "LRU 题目二", null);
            String fpL3 = QuizCacheStore.fingerprint("judge", "LRU 题目三", null);
            String fpL4 = QuizCacheStore.fingerprint("judge", "LRU 题目四", null);
            // lookup l1 刷新其 lastUsedAt -> l2 成为最久未使用
            check("LRU touch l1", lru.lookup(fpL1) != null);
            lru.put(l4);
            check("LRU size capped at 3", lru.size() == 3);
            check("LRU evicted l2, kept l1/l3/l4",
                    lru.lookup(fpL2) == null
                            && lru.lookup(fpL1) != null
                            && lru.lookup(fpL3) != null
                            && lru.lookup(fpL4) != null);

            // 7. exportJson & importJson（SAF 校验、5MB 限制、schemaVersion、损坏 JSON、主观题过滤、合并、超长字段）
            File ioFile = new File(tmpDir, "io.json");
            QuizCacheStore ioStore = new QuizCacheStore(ioFile);
            ioStore.put(makeEntry("0", v1StemA, v1OptsA, Arrays.asList("A. TCP/IP协议族"), 0.80, 1000L, 1000L));
            ioStore.put(makeEntry("3", v3Stem, null, Arrays.asList("正确"), 0.90, 2000L, 2000L));

            String exported = ioStore.exportJson();
            Map<String, Object> expRoot = MiniJson.parseObject(exported);
            check("exportJson schemaVersion == 1", MiniJson.asLong(expRoot, "schemaVersion", -1L) == 1L);
            check("exportJson has exportedAt > 0", MiniJson.asLong(expRoot, "exportedAt", 0L) > 0L);
            check("exportJson entries size == 2", MiniJson.asList(expRoot, "entries").size() == 2);

            // 拒绝无效输入
            QuizCacheStore.ImportStats stNull = ioStore.importJson(null);
            check("importJson rejects null", stNull.error != null && !stNull.error.isEmpty());
            QuizCacheStore.ImportStats stEmpty = ioStore.importJson("   ");
            check("importJson rejects empty", stEmpty.error != null && !stEmpty.error.isEmpty());
            QuizCacheStore.ImportStats stMalformed = ioStore.importJson("{bad");
            check("importJson rejects malformed json", stMalformed.error != null && !stMalformed.error.isEmpty());
            QuizCacheStore.ImportStats stBadVer = ioStore.importJson("{\"schemaVersion\":2,\"entries\":[]}");
            check("importJson rejects schemaVersion != 1", stBadVer.error != null && !stBadVer.error.isEmpty());
            QuizCacheStore.ImportStats stMissingVer = ioStore.importJson("{\"entries\":[]}");
            check("importJson rejects missing schemaVersion", stMissingVer.error != null && !stMissingVer.error.isEmpty());
            QuizCacheStore.ImportStats stBadEntries = ioStore.importJson("{\"schemaVersion\":1,\"entries\":\"not-a-list\"}");
            check("importJson rejects non-list entries", stBadEntries.error != null && !stBadEntries.error.isEmpty());

            // > 5MB 拒绝（ASCII 与多字节 UTF-8 均校验）
            String bigPayload = "{\"schemaVersion\":1,\"entries\":[],\"pad\":\""
                    + repeat("a", QuizCacheStore.MAX_IMPORT_BYTES + 16) + "\"}";
            QuizCacheStore.ImportStats stTooBig = ioStore.importJson(bigPayload);
            check("importJson rejects > 5MB ASCII", stTooBig.error != null && !stTooBig.error.isEmpty());

            String bigUtf8Payload = "{\"schemaVersion\":1,\"entries\":[],\"pad\":\""
                    + repeat("中", 1800000) + "\"}"; // 1.8M chars < 5M chars, 但 UTF-8 约 5.4MB > 5MB
            QuizCacheStore.ImportStats stTooBigUtf8 = ioStore.importJson(bigUtf8Payload);
            check("importJson rejects > 5MB multibyte UTF-8",
                    stTooBigUtf8.error != null && !stTooBigUtf8.error.isEmpty());

            // importJson 触发 LRU cap 淘汰
            File lruImportFile = new File(tmpDir, "lru_import.json");
            QuizCacheStore lruImport = new QuizCacheStore(lruImportFile, 2);
            String capImportJson = "{\"schemaVersion\":1,\"entries\":["
                    + "{\"type\":\"judge\",\"stem\":\"导入淘汰1\",\"options\":[],\"answer\":[\"正确\"],\"confidence\":0.9,\"updatedAt\":1000,\"lastUsedAt\":1000},"
                    + "{\"type\":\"judge\",\"stem\":\"导入淘汰2\",\"options\":[],\"answer\":[\"正确\"],\"confidence\":0.9,\"updatedAt\":2000,\"lastUsedAt\":2000},"
                    + "{\"type\":\"judge\",\"stem\":\"导入淘汰3\",\"options\":[],\"answer\":[\"正确\"],\"confidence\":0.9,\"updatedAt\":3000,\"lastUsedAt\":3000}"
                    + "]}";
            QuizCacheStore.ImportStats stCap = lruImport.importJson(capImportJson);
            check("importJson enforces LRU cap",
                    (stCap.error == null || stCap.error.isEmpty())
                            && lruImport.size() == 2
                            && lruImport.lookup(QuizCacheStore.fingerprint("judge", "导入淘汰1", null)) == null
                            && lruImport.lookup(QuizCacheStore.fingerprint("judge", "导入淘汰3", null)) != null);

            // 混合导入：1 条更高置信度合法更新 + 1 条更低置信度跳过 + 1 条新填空题 + 2 条主观题跳过 + 1 条伪造 fp 投毒跳过
            String mixedImport = "{"
                    + "\"schemaVersion\":1,"
                    + "\"entries\":["
                    + "{\"fp\":\"" + fpV1A + "\",\"type\":\"single\",\"stem\":\"计算机网络的核心协议(tcp/ip)是什么?\",\"options\":[\"A. FTP协议\",\"B、TCP/IP协议族\",\"C HTTP协议\",\"(D) UDP协议\"],\"answer\":[\"B、UDP协议\"],\"confidence\":0.95,\"updatedAt\":500},"
                    + "{\"fp\":\"" + fpV3 + "\",\"type\":\"judge\",\"stem\":\"" + v3Stem + "\",\"options\":[],\"answer\":[\"错误\"],\"confidence\":0.50,\"updatedAt\":99999},"
                    + "{\"type\":\"2\",\"stem\":\"" + v4Stem + "\",\"options\":[],\"answer\":[\"404 Not Found\"],\"confidence\":0.85,\"updatedAt\":3000},"
                    + "{\"type\":\"subjective\",\"stem\":\"谈谈你对人工智能的看法\",\"options\":[],\"answer\":[\"主观答案\"],\"confidence\":0.99,\"updatedAt\":4000},"
                    + "{\"type\":\"4\",\"stem\":\"数字4主观题\",\"options\":[],\"answer\":[\"主观答案\"],\"confidence\":0.99,\"updatedAt\":4000},"
                    + "{\"fp\":\"" + fpV1A + "\",\"type\":\"judge\",\"stem\":\"伪造指纹投毒题干\",\"options\":[],\"answer\":[\"投毒答案\"],\"confidence\":1.0,\"updatedAt\":999999}"
                    + "]}";
            QuizCacheStore.ImportStats stMixed = ioStore.importJson(mixedImport);
            check("mixed import no error", stMixed.error == null || stMixed.error.isEmpty());
            check("mixed import counts imported=1 updated=1 skipped=4",
                    stMixed.imported == 1 && stMixed.updated == 1 && stMixed.skipped == 4);
            check("mixed import updated higher confidence & stripped prefix (not poisoned)",
                    Arrays.asList("UDP协议").equals(ioStore.lookup(fpV1A).answer));
            check("mixed import preserved higher confidence on v3",
                    Arrays.asList("正确").equals(ioStore.lookup(fpV3).answer));
            check("mixed import added v4",
                    ioStore.lookup(fpV4) != null && Arrays.asList("404 Not Found").equals(ioStore.lookup(fpV4).answer));

            // SAF 导入严格拒绝超长字段（stem / options 数量 / option 长度 / answer 数量 / answer 长度）与伪造 fp
            int sizeBeforeBadImport = ioStore.size();
            StringBuilder tooManyOptsJson = new StringBuilder("[");
            for (int i = 0; i <= QuizCacheStore.MAX_OPTIONS; i++) {
                if (i > 0) tooManyOptsJson.append(',');
                tooManyOptsJson.append("\"opt").append(i).append('"');
            }
            tooManyOptsJson.append(']');
            String badFieldsImport = "{"
                    + "\"schemaVersion\":1,"
                    + "\"entries\":["
                    + "{\"type\":\"judge\",\"stem\":\"" + repeat("长", QuizCacheStore.MAX_STEM_LEN + 1) + "\",\"options\":[],\"answer\":[\"正确\"],\"confidence\":0.9},"
                    + "{\"type\":\"single\",\"stem\":\"选项数量超限\",\"options\":" + tooManyOptsJson.toString() + ",\"answer\":[\"opt0\"],\"confidence\":0.9},"
                    + "{\"type\":\"single\",\"stem\":\"单选项超长\",\"options\":[\"A. " + repeat("选", QuizCacheStore.MAX_OPTION_LEN) + "\"],\"answer\":[\"短答案\"],\"confidence\":0.9},"
                    + "{\"type\":\"fill\",\"stem\":\"答案数量超限\",\"options\":[],\"answer\":" + tooManyOptsJson.toString() + ",\"confidence\":0.9},"
                    + "{\"type\":\"fill\",\"stem\":\"单答案超长\",\"options\":[],\"answer\":[\"" + repeat("答", QuizCacheStore.MAX_OPTION_LEN + 1) + "\"],\"confidence\":0.9},"
                    + "{\"fp\":\"00000000000000000000000000000000\",\"type\":\"judge\",\"stem\":\"显式fp不匹配\",\"options\":[],\"answer\":[\"正确\"],\"confidence\":0.9}"
                    + "]}";
            QuizCacheStore.ImportStats stBadFields = ioStore.importJson(badFieldsImport);
            check("importJson strictly skips oversized fields & mismatched fp",
                    (stBadFields.error == null || stBadFields.error.isEmpty())
                            && stBadFields.imported == 0
                            && stBadFields.updated == 0
                            && stBadFields.skipped == 6
                            && ioStore.size() == sizeBeforeBadImport);

            check("ImportStats.toJson valid", MiniJson.parseObject(stMixed.toJson()).containsKey("imported"));
            check("Entry.toJson valid", MiniJson.parseObject(ioStore.lookup(fpV1A).toJson()).containsKey("fp"));

            // 批量 LRU 淘汰回归（excess > 1 走 O(N log N) 路径）
            File batchLruFile = new File(tmpDir, "batch_lru.json");
            QuizCacheStore batchLru = new QuizCacheStore(batchLruFile, 3);
            StringBuilder batchSb = new StringBuilder("{\"schemaVersion\":1,\"entries\":[");
            for (int i = 1; i <= 10; i++) {
                if (i > 1) batchSb.append(',');
                batchSb.append("{\"type\":\"judge\",\"stem\":\"批量LRU题").append(i)
                        .append("\",\"options\":[],\"answer\":[\"正确\"],\"confidence\":0.9,\"updatedAt\":")
                        .append(1000L + i).append(",\"lastUsedAt\":").append(1000L + i).append('}');
            }
            batchSb.append("]}");
            QuizCacheStore.ImportStats stBatch = batchLru.importJson(batchSb.toString());
            check("batch LRU import caps at 3 keeping newest #8/#9/#10",
                    (stBatch.error == null || stBatch.error.isEmpty())
                            && batchLru.size() == 3
                            && batchLru.lookup(QuizCacheStore.fingerprint("judge", "批量LRU题1", null)) == null
                            && batchLru.lookup(QuizCacheStore.fingerprint("judge", "批量LRU题7", null)) == null
                            && batchLru.lookup(QuizCacheStore.fingerprint("judge", "批量LRU题8", null)) != null
                            && batchLru.lookup(QuizCacheStore.fingerprint("judge", "批量LRU题10", null)) != null);

            // 8. putNormalized 单次剥离回归（JS 已剥离一次的 "A tree" vs "tree" 绝不二次剥离）
            File normFile = new File(tmpDir, "put_normalized.json");
            QuizCacheStore normStore = new QuizCacheStore(normFile);
            String treeStem = "Which data structure has no cycles?";
            List<String> rawTreeOpts = Arrays.asList("A. A tree", "B. tree");
            List<String> shuffledTreeOpts = Arrays.asList("A. tree", "B. A tree");
            String treeFp = QuizCacheStore.fingerprint("0", treeStem, rawTreeOpts);
            String shuffledTreeFp = QuizCacheStore.fingerprint("0", treeStem, shuffledTreeOpts);
            check("A tree vs tree shuffled fingerprints identical", treeFp.equals(shuffledTreeFp));

            QuizCacheStore.Entry jsNormalized = new QuizCacheStore.Entry();
            jsNormalized.fp = treeFp;
            jsNormalized.type = "single";
            jsNormalized.stem = treeStem;
            jsNormalized.options = Arrays.asList("A tree", "tree");
            jsNormalized.answer = Arrays.asList("A tree");
            jsNormalized.confidence = 0.95;
            jsNormalized.updatedAt = 2000L;
            check("putNormalized accepts normalized objective entry", normStore.putNormalized(jsNormalized));

            QuizCacheStore.Entry treeHit = normStore.lookup(shuffledTreeFp);
            check("putNormalized preserves 'A tree' without stripping 'A ' a second time",
                    treeHit != null
                            && Arrays.asList("A tree", "tree").equals(treeHit.options)
                            && Arrays.asList("A tree").equals(treeHit.answer));
            QuizCacheStore normReload = new QuizCacheStore(normFile);
            QuizCacheStore.Entry treeReloadHit = normReload.lookup(shuffledTreeFp);
            check("putNormalized reload preserves 'A tree' intact",
                    treeReloadHit != null
                            && Arrays.asList("A tree").equals(treeReloadHit.answer));

            QuizCacheStore.Entry subjNorm = new QuizCacheStore.Entry();
            subjNorm.fp = "deadbeef";
            subjNorm.type = "4";
            subjNorm.stem = "简答题不应被 putNormalized 写入";
            subjNorm.answer = Arrays.asList("参考答案");
            subjNorm.confidence = 0.99;
            check("putNormalized still rejects subjective type", !normStore.putNormalized(subjNorm));

            // 9. Prefs.K_QUIZ_CACHE_ENABLED 反射检查
            check("Prefs.K_QUIZ_CACHE_ENABLED value", "quiz_cache_enabled".equals(Prefs.K_QUIZ_CACHE_ENABLED));
            Method mGet = Prefs.class.getMethod("quizCacheEnabled", Context.class);
            Method mSave = Prefs.class.getMethod("saveQuizCacheEnabled", Context.class, boolean.class);
            check("Prefs quizCacheEnabled signatures",
                    mGet.getReturnType() == boolean.class && mSave.getReturnType() == void.class);

            System.out.println("RESULT passed=" + passed + " failed=" + failed);
            if (failed > 0) System.exit(1);
        } finally {
            deleteRec(tmpDir);
        }
    }
}
