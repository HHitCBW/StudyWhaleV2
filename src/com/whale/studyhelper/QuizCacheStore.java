package com.whale.studyhelper;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 本地智能题库缓存存储（纯 Java，基于 MiniJson 序列化与原子文件落盘，支持桌面 JVM 单测）。
 *
 * <p>设计约束：
 * <ul>
 *   <li>严禁缓存主观题与未知题型，仅缓存 single / multiple / fill / judge。</li>
 *   <li>选择题选项与答案在写入/导入时剥离一次前导字母标号；磁盘重载不二次剥离以保持幂等。</li>
 *   <li>外部 SAF 导入严格校验大小（5MB）、schemaVersion、字段长度上限与规范指纹（防伪造 fp 投毒）。</li>
 *   <li>使用 SHA-256 前 16 字节（32 位小写十六进制）作为题目指纹，确保与前端 JS 字节级一致。</li>
 *   <li>所有写盘操作均采用同目录 .tmp 临时文件 + 原子替换，避免半写入损坏。</li>
 * </ul>
 */
final class QuizCacheStore {
    static final int SCHEMA_VERSION = 1;
    static final int MAX_ENTRIES = 5000;
    static final int MAX_IMPORT_BYTES = 5 * 1024 * 1024;
    static final int MAX_STEM_LEN = 500;
    static final int MAX_OPTION_LEN = 300;
    static final int MAX_OPTIONS = 20;

    /** 内部自有落盘文件的读取上限（独立于 5MB 外部导入限制，防止满载缓存重启被误清空）。 */
    private static final int MAX_DISK_BYTES = 64 * 1024 * 1024;
    private static final int MAX_FP_LEN = 64;
    private static final double CONF_EPS = 1e-9;
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private static final Pattern PREFIX_RE = Pattern.compile(
            "^(?:(?:\\d+[\\.\\、\\)\\:]\\s*)|(?:[\\[\\(\\【]?(?:单选题?|多选题?|判断题?|填空题?|简答题?|论述题?)[\\]\\)\\】]?\\s*))");
    private static final Pattern OPT_PREFIX_RE = Pattern.compile(
            "^(?:[\\(\\[\\【]?[A-Ha-h][\\]\\)\\】]?[\\.\\、\\)\\:\\s]\\s*)");
    private static final Pattern WS_RE = Pattern.compile("\\s+");

    static final class Entry {
        String fp = "";
        String type = "";
        String stem = "";
        List<String> options = new ArrayList<String>();
        List<String> answer = new ArrayList<String>();
        double confidence = 0.0;
        int hits = 0;
        long updatedAt = 0L;
        long lastUsedAt = 0L;

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("fp", nonNull(fp));
            m.put("type", nonNull(type));
            m.put("stem", nonNull(stem));
            m.put("options", options == null ? Collections.<String>emptyList() : new ArrayList<String>(options));
            m.put("answer", answer == null ? Collections.<String>emptyList() : new ArrayList<String>(answer));
            m.put("confidence", Double.valueOf(clampConfidence(confidence)));
            m.put("hits", Integer.valueOf(Math.max(0, hits)));
            m.put("updatedAt", Long.valueOf(updatedAt));
            m.put("lastUsedAt", Long.valueOf(lastUsedAt));
            return m;
        }

        String toJson() {
            return MiniJson.stringify(toMap());
        }
    }

    static final class ImportStats {
        int imported = 0;
        int updated = 0;
        int skipped = 0;
        String error = "";

        String toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("imported", Integer.valueOf(imported));
            m.put("updated", Integer.valueOf(updated));
            m.put("skipped", Integer.valueOf(skipped));
            m.put("error", nonNull(error));
            return MiniJson.stringify(m);
        }
    }

    private static final class EvictCandidate {
        final String key;
        final long lastUsedAt;
        final long updatedAt;
        final int order;

        EvictCandidate(String key, long lastUsedAt, long updatedAt, int order) {
            this.key = key;
            this.lastUsedAt = lastUsedAt;
            this.updatedAt = updatedAt;
            this.order = order;
        }
    }

    private static final Object SHARED_LOCK = new Object();
    private static File sharedDir = null;
    private static QuizCacheStore sharedInstance = null;

    private final File file;
    private final int maxEntries;
    private final Map<String, Entry> entries = new LinkedHashMap<String, Entry>();
    private long version = 1L;

    /** 获取应用进程内共享的本地题库单例，避免 Activity 与 Service 各自持有副本导致覆盖或 .tmp 竞态。 */
    static QuizCacheStore shared(Context ctx) {
        if (ctx == null) {
            throw new IllegalArgumentException("Context must not be null");
        }
        Context app = ctx.getApplicationContext();
        File dir = (app != null ? app : ctx).getFilesDir();
        synchronized (SHARED_LOCK) {
            if (sharedInstance != null && dir.equals(sharedDir)) {
                return sharedInstance;
            }
            sharedDir = dir;
            sharedInstance = new QuizCacheStore(new File(dir, "quiz_cache.json"));
            return sharedInstance;
        }
    }

    QuizCacheStore(File file) {
        this(file, MAX_ENTRIES);
    }

    QuizCacheStore(File file, int maxEntries) {
        this.file = file;
        this.maxEntries = Math.max(1, maxEntries);
        loadFromDisk();
    }

    synchronized long version() {
        return version;
    }

    /** 将平台原始题型编码或语义题型统一映射为公开语义题型。 */
    static String mapQuestionType(String rawType) {
        if (rawType == null) return "";
        String t = rawType.trim().toLowerCase(Locale.ROOT);
        if ("0".equals(t) || "single".equals(t)) return "single";
        if ("1".equals(t) || "multiple".equals(t)) return "multiple";
        if ("2".equals(t) || "fill".equals(t)) return "fill";
        if ("3".equals(t) || "judge".equals(t)) return "judge";
        if ("4".equals(t) || "5".equals(t) || "6".equals(t)
                || "7".equals(t) || "9".equals(t) || "subjective".equals(t)) {
            return "subjective";
        }
        return "";
    }

    /** 仅允许客观题（单选/多选/填空/判断）写入本地题库缓存。 */
    static boolean isCacheableType(String semanticType) {
        return "single".equals(semanticType)
                || "multiple".equals(semanticType)
                || "fill".equals(semanticType)
                || "judge".equals(semanticType);
    }

    /** 全角字符转半角：U+3000 转空格，U+FF01..U+FF5E 转对应 ASCII。 */
    static String toHalfWidth(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0, n = s.length(); i < n; i++) {
            char c = s.charAt(i);
            if (c == '\u3000') {
                sb.append(' ');
            } else if (c >= '\uFF01' && c <= '\uFF5E') {
                sb.append((char) (c - 0xFEE0));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** 规范化题目文本：全角转半角 -> 反复剥离题号/题型前缀 -> 空白折叠 -> 小写。 */
    static String normalizeText(String s) {
        if (s == null) return "";
        String cur = toHalfWidth(s).trim();
        while (!cur.isEmpty()) {
            Matcher m = PREFIX_RE.matcher(cur);
            if (!m.lookingAt() || m.end() == 0) {
                break;
            }
            cur = cur.substring(m.end());
        }
        return WS_RE.matcher(cur).replaceAll(" ").trim().toLowerCase(Locale.ROOT);
    }

    /** 剥离选择题选项或答案前导字母标签（如 A. / B、 / C  / (D) / A)）。 */
    static String stripOptionPrefix(String opt) {
        if (opt == null) return "";
        String cur = toHalfWidth(opt).trim();
        Matcher m = OPT_PREFIX_RE.matcher(cur);
        if (m.lookingAt() && m.end() > 0) {
            cur = cur.substring(m.end());
        }
        return cur.trim();
    }

    /** 计算题目指纹：SHA-256(type + "|" + normStem + "|" + joinedSortedOptions) 的前 32 位小写十六进制。 */
    static String fingerprint(String rawOrSemanticType, String stem, List<String> options) {
        String type = mapQuestionType(rawOrSemanticType);
        String normStem = normalizeText(stem);
        String joinedOptions = "";
        if (options != null && ("single".equals(type) || "multiple".equals(type))) {
            List<String> normOpts = new ArrayList<String>(options.size());
            for (String o : options) {
                if (o == null) continue;
                String cleaned = normalizeText(stripOptionPrefix(o));
                if (!cleaned.isEmpty()) {
                    normOpts.add(cleaned);
                }
            }
            Collections.sort(normOpts);
            if (!normOpts.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < normOpts.size(); i++) {
                    if (i > 0) sb.append('\u001f');
                    sb.append(normOpts.get(i));
                }
                joinedOptions = sb.toString();
            }
        }
        String payload = type + "|" + normStem + "|" + joinedOptions;
        return sha256Hex32(payload);
    }

    /** 基于已剥离选项前缀的列表计算规范指纹，仅用于识别合法 exportJson 导出的已规范化选择题条目。 */
    private static String fingerprintWithoutStrip(String semanticType, String stem, List<String> alreadyStrippedOptions) {
        String type = mapQuestionType(semanticType);
        String normStem = normalizeText(stem);
        String joinedOptions = "";
        if (alreadyStrippedOptions != null && ("single".equals(type) || "multiple".equals(type))) {
            List<String> normOpts = new ArrayList<String>(alreadyStrippedOptions.size());
            for (String o : alreadyStrippedOptions) {
                if (o == null) continue;
                String cleaned = normalizeText(o);
                if (!cleaned.isEmpty()) {
                    normOpts.add(cleaned);
                }
            }
            Collections.sort(normOpts);
            if (!normOpts.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < normOpts.size(); i++) {
                    if (i > 0) sb.append('\u001f');
                    sb.append(normOpts.get(i));
                }
                joinedOptions = sb.toString();
            }
        }
        return sha256Hex32(type + "|" + normStem + "|" + joinedOptions);
    }

    synchronized Entry lookup(String fp) {
        if (fp == null) return null;
        String key = fp.trim();
        if (key.isEmpty()) return null;
        Entry e = entries.get(key);
        if (e == null) return null;
        e.hits++;
        long now = System.currentTimeMillis();
        e.lastUsedAt = Math.max(now, e.lastUsedAt);
        version++;
        persist();
        return copyOf(e);
    }

    synchronized boolean put(Entry raw) {
        long now = System.currentTimeMillis();
        Entry clean = sanitizeForPut(raw, now);
        if (clean == null) return false;
        return insertCleanEntry(clean);
    }

    /**
     * 写入已由前端规范化（已剥离一次选择题选项/答案前缀）的条目：
     * 仅做题型白名单、非空、长度截断与指纹校验，绝不二次调用 stripOptionPrefix（防止 "A tree" 被误剥离为 "tree"）。
     */
    synchronized boolean putNormalized(Entry raw) {
        long now = System.currentTimeMillis();
        Entry clean = sanitizeNormalizedForPut(raw, now);
        if (clean == null) return false;
        return insertCleanEntry(clean);
    }

    private boolean insertCleanEntry(Entry clean) {
        Entry existing = entries.get(clean.fp);
        if (existing != null) {
            if (!shouldReplaceOnPut(existing, clean)) {
                return false;
            }
            clean.hits = Math.max(existing.hits, clean.hits);
            clean.lastUsedAt = Math.max(existing.lastUsedAt, clean.lastUsedAt);
        }

        entries.put(clean.fp, clean);
        evictIfNeeded();
        version++;
        persist();
        return true;
    }

    synchronized List<Entry> search(String query, int limit) {
        if (limit <= 0) return Collections.emptyList();
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<Entry> matched = new ArrayList<Entry>();
        for (Entry e : entries.values()) {
            if (q.isEmpty() || matchesQuery(e, q)) {
                matched.add(copyOf(e));
            }
        }
        Collections.sort(matched, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                int cmp = Long.compare(b.lastUsedAt, a.lastUsedAt);
                if (cmp != 0) return cmp;
                return Long.compare(b.updatedAt, a.updatedAt);
            }
        });
        if (matched.size() > limit) {
            return new ArrayList<Entry>(matched.subList(0, limit));
        }
        return matched;
    }

    synchronized boolean delete(String fp) {
        if (fp == null) return false;
        String key = fp.trim();
        if (key.isEmpty()) return false;
        Entry removed = entries.remove(key);
        if (removed == null) return false;
        version++;
        persist();
        return true;
    }

    synchronized void clear() {
        entries.clear();
        version++;
        persist();
    }

    synchronized int size() {
        return entries.size();
    }

    /** 统计本地题库所有条目累计命中次数之和。 */
    synchronized int totalHits() {
        int sum = 0;
        for (Entry e : entries.values()) {
            if (e != null && e.hits > 0) {
                sum += e.hits;
            }
        }
        return sum;
    }

    /** 人工修订已有题库条目的答案（置信度提升为 1.0）。 */
    synchronized boolean updateAnswer(String fp, List<String> newAnswers) {
        if (fp == null || newAnswers == null || newAnswers.isEmpty()) return false;
        String key = fp.trim();
        Entry existing = entries.get(key);
        if (existing == null) return false;
        boolean isChoice = "single".equals(existing.type) || "multiple".equals(existing.type);
        List<String> cleanAns = new ArrayList<String>();
        for (String a : newAnswers) {
            if (cleanAns.size() >= MAX_OPTIONS) break;
            if (a == null) continue;
            String s = isChoice ? stripOptionPrefix(a) : a.trim();
            s = trimAndTruncate(s, MAX_OPTION_LEN);
            if (!s.isEmpty()) cleanAns.add(s);
        }
        if (cleanAns.isEmpty()) return false;
        existing.answer = cleanAns;
        existing.confidence = 1.0;
        long now = System.currentTimeMillis();
        existing.updatedAt = now;
        existing.lastUsedAt = Math.max(existing.lastUsedAt, now);
        version++;
        persist();
        return true;
    }

    synchronized String exportJson() {
        Map<String, Object> root = new LinkedHashMap<String, Object>();
        root.put("schemaVersion", Integer.valueOf(SCHEMA_VERSION));
        root.put("exportedAt", Long.valueOf(System.currentTimeMillis()));
        List<Object> arr = new ArrayList<Object>(entries.size());
        for (Entry e : entries.values()) {
            arr.add(e.toMap());
        }
        root.put("entries", arr);
        return MiniJson.stringify(root);
    }

    synchronized ImportStats importJson(String rawJson) {
        ImportStats stats = new ImportStats();
        if (rawJson == null || rawJson.trim().isEmpty()) {
            stats.error = "empty_json";
            return stats;
        }
        if (exceedsUtf8Bytes(rawJson, MAX_IMPORT_BYTES)) {
            stats.error = "file_too_large";
            return stats;
        }

        Map<String, Object> root;
        try {
            root = MiniJson.parseObject(rawJson);
        } catch (Throwable t) {
            stats.error = "invalid_json";
            return stats;
        }

        Object verObj = root.get("schemaVersion");
        if (!(verObj instanceof Number)
                || ((Number) verObj).intValue() != SCHEMA_VERSION
                || Math.abs(((Number) verObj).doubleValue() - SCHEMA_VERSION) > 1e-9) {
            stats.error = "unsupported_schema_version";
            return stats;
        }

        Object entriesObj = root.get("entries");
        if (!(entriesObj instanceof List)) {
            stats.error = "invalid_entries";
            return stats;
        }

        @SuppressWarnings("unchecked")
        List<Object> list = (List<Object>) entriesObj;
        long now = System.currentTimeMillis();
        boolean changed = false;

        for (Object item : list) {
            if (!(item instanceof Map)) {
                stats.skipped++;
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> m = (Map<String, Object>) item;
            Entry clean = validateAndBuildImportedEntry(m, now);
            if (clean == null) {
                stats.skipped++;
                continue;
            }
            Entry existing = entries.get(clean.fp);
            if (existing == null) {
                entries.put(clean.fp, clean);
                stats.imported++;
                changed = true;
            } else if (shouldReplaceOnImport(existing, clean)) {
                clean.hits = Math.max(existing.hits, clean.hits);
                clean.lastUsedAt = Math.max(existing.lastUsedAt, clean.lastUsedAt);
                entries.put(clean.fp, clean);
                stats.updated++;
                changed = true;
            } else {
                stats.skipped++;
            }
        }

        if (changed) {
            evictIfNeeded();
            version++;
            persist();
        }
        return stats;
    }

    private void loadFromDisk() {
        entries.clear();
        String raw = readTextUtf8(file, MAX_DISK_BYTES);
        if (raw == null || raw.trim().isEmpty()) return;
        try {
            Map<String, Object> root = MiniJson.parseObject(raw);
            List<Object> list = MiniJson.asList(root, "entries");
            long now = System.currentTimeMillis();
            for (Object item : list) {
                if (!(item instanceof Map)) continue;
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) item;
                Entry parsed = parseEntryFromDiskMap(m);
                // 磁盘重载的条目已经完成规范化，绝不二次调用 stripOptionPrefix（防止 "A binary tree" 等被再次剥离）
                Entry clean = sanitizeFromDisk(parsed, now);
                if (clean != null) {
                    entries.put(clean.fp, clean);
                }
            }
            evictIfNeeded();
        } catch (Throwable ignored) {
            // 损坏文件容错为空库，不崩溃
            entries.clear();
        }
    }

    private void persist() {
        if (file == null) return;
        try {
            writeTextAtomic(file, exportJson());
        } catch (IOException ignored) {
            // 落盘失败时不破坏内存缓存
        }
    }

    private void evictIfNeeded() {
        int excess = entries.size() - maxEntries;
        if (excess <= 0) return;

        if (excess == 1) {
            String oldestKey = null;
            Entry oldest = null;
            for (Map.Entry<String, Entry> me : entries.entrySet()) {
                Entry cur = me.getValue();
                if (oldest == null
                        || cur.lastUsedAt < oldest.lastUsedAt
                        || (cur.lastUsedAt == oldest.lastUsedAt && cur.updatedAt < oldest.updatedAt)) {
                    oldest = cur;
                    oldestKey = me.getKey();
                }
            }
            if (oldestKey != null) {
                entries.remove(oldestKey);
            } else {
                Iterator<String> it = entries.keySet().iterator();
                if (it.hasNext()) {
                    it.next();
                    it.remove();
                }
            }
            return;
        }

        // 批量淘汰：单次 O(N log N) 排序后一次性删除最旧的 excess 条
        List<EvictCandidate> all = new ArrayList<EvictCandidate>(entries.size());
        int idx = 0;
        for (Map.Entry<String, Entry> me : entries.entrySet()) {
            Entry e = me.getValue();
            all.add(new EvictCandidate(me.getKey(), e.lastUsedAt, e.updatedAt, idx++));
        }
        Collections.sort(all, new Comparator<EvictCandidate>() {
            @Override
            public int compare(EvictCandidate a, EvictCandidate b) {
                int cmp = Long.compare(a.lastUsedAt, b.lastUsedAt);
                if (cmp != 0) return cmp;
                cmp = Long.compare(a.updatedAt, b.updatedAt);
                if (cmp != 0) return cmp;
                return Integer.compare(a.order, b.order);
            }
        });
        for (int i = 0; i < excess; i++) {
            entries.remove(all.get(i).key);
        }
    }

    private static boolean shouldReplaceOnPut(Entry existing, Entry incoming) {
        if (incoming.confidence > existing.confidence + CONF_EPS) return true;
        return Math.abs(incoming.confidence - existing.confidence) <= CONF_EPS
                && incoming.updatedAt >= existing.updatedAt;
    }

    private static boolean shouldReplaceOnImport(Entry existing, Entry incoming) {
        if (incoming.confidence > existing.confidence + CONF_EPS) return true;
        return Math.abs(incoming.confidence - existing.confidence) <= CONF_EPS
                && incoming.updatedAt > existing.updatedAt;
    }

    private static boolean matchesQuery(Entry e, String q) {
        if (e.stem != null && e.stem.toLowerCase(Locale.ROOT).contains(q)) {
            return true;
        }
        if (e.answer != null) {
            for (String a : e.answer) {
                if (a != null && a.toLowerCase(Locale.ROOT).contains(q)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 外部不可信 SAF 导入严格校验：
     * 拒绝主观题/未知题型、超长 stem/option/answer、超多 options/answer、以及与规范指纹不匹配的显式 fp。
     */
    private static Entry validateAndBuildImportedEntry(Map<String, Object> m, long now) {
        if (m == null) return null;
        String type = mapQuestionType(MiniJson.asString(m, "type", ""));
        if (!isCacheableType(type)) return null;

        Object stemObj = m.get("stem");
        if (!(stemObj instanceof String)) return null;
        String rawStem = ((String) stemObj).trim();
        if (rawStem.isEmpty() || rawStem.length() > MAX_STEM_LEN) return null;

        List<String> rawOpts = parseStrictStringList(m.get("options"), true);
        if (rawOpts == null) return null;

        List<String> rawAns = parseStrictStringList(m.get("answer"), false);
        if (rawAns == null || rawAns.isEmpty()) return null;

        boolean isChoice = "single".equals(type) || "multiple".equals(type);
        String canonicalFp = fingerprint(type, rawStem, rawOpts);
        String finalFp = canonicalFp;
        boolean alreadyStripped = false;

        Object fpObj = m.get("fp");
        if (fpObj != null) {
            if (!(fpObj instanceof String)) return null;
            String explicitFp = ((String) fpObj).trim();
            if (!explicitFp.isEmpty()) {
                if (canonicalFp.equals(explicitFp)) {
                    finalFp = canonicalFp;
                } else if (isChoice && explicitFp.equals(fingerprintWithoutStrip(type, rawStem, rawOpts))) {
                    // 合法 exportJson 导出的已剥离选项（如 "A binary tree" / "C language"），避免二次剥离
                    finalFp = explicitFp;
                    alreadyStripped = true;
                } else {
                    return null;
                }
            }
        }

        boolean stripChoice = isChoice && !alreadyStripped;
        List<String> cleanOpts = new ArrayList<String>(rawOpts.size());
        for (String o : rawOpts) {
            String s = stripChoice ? stripOptionPrefix(o) : o.trim();
            if (!s.isEmpty()) {
                cleanOpts.add(s);
            }
        }

        List<String> cleanAns = new ArrayList<String>(rawAns.size());
        for (String a : rawAns) {
            String s = stripChoice ? stripOptionPrefix(a) : a.trim();
            if (!s.isEmpty()) {
                cleanAns.add(s);
            }
        }
        if (cleanAns.isEmpty()) return null;

        long hits = MiniJson.asLong(m, "hits", 0L);
        long updatedAt = MiniJson.asLong(m, "updatedAt", 0L);
        long lastUsedAt = MiniJson.asLong(m, "lastUsedAt", 0L);

        Entry out = new Entry();
        out.fp = finalFp;
        out.type = type;
        out.stem = rawStem;
        out.options = cleanOpts;
        out.answer = cleanAns;
        out.confidence = clampConfidence(MiniJson.asDouble(m, "confidence", 0.0));
        out.hits = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, hits));
        out.updatedAt = updatedAt > 0L ? updatedAt : now;
        out.lastUsedAt = lastUsedAt > 0L ? lastUsedAt : out.updatedAt;
        return out;
    }

    /**
     * 严格解析 SAF 导入列表：任一元素超 MAX_OPTION_LEN 或总数超 MAX_OPTIONS 直接返回 null 拒绝整条记录。
     */
    private static List<String> parseStrictStringList(Object obj, boolean allowMissing) {
        if (obj == null) {
            return allowMissing ? new ArrayList<String>() : null;
        }
        if (!(obj instanceof List)) return null;
        @SuppressWarnings("unchecked")
        List<Object> raw = (List<Object>) obj;
        if (raw.size() > MAX_OPTIONS) return null;
        List<String> out = new ArrayList<String>(raw.size());
        for (Object elem : raw) {
            String s;
            if (elem instanceof String) {
                s = ((String) elem).trim();
            } else if (elem instanceof Number || elem instanceof Boolean) {
                s = String.valueOf(elem).trim();
            } else {
                return null;
            }
            if (s.length() > MAX_OPTION_LEN) return null;
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }

    private static Entry parseEntryFromDiskMap(Map<String, Object> m) {
        if (m == null) return null;
        Object ansObj = m.get("answer");
        if (!(ansObj instanceof List)) {
            return null;
        }
        Entry e = new Entry();
        e.fp = MiniJson.asString(m, "fp", "");
        e.type = MiniJson.asString(m, "type", "");
        e.stem = MiniJson.asString(m, "stem", "");
        e.options = extractDiskStringList(m.get("options"));
        e.answer = extractDiskStringList(ansObj);
        e.confidence = MiniJson.asDouble(m, "confidence", 0.0);
        long hits = MiniJson.asLong(m, "hits", 0L);
        e.hits = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, hits));
        e.updatedAt = MiniJson.asLong(m, "updatedAt", 0L);
        e.lastUsedAt = MiniJson.asLong(m, "lastUsedAt", 0L);
        return e;
    }

    private static List<String> extractDiskStringList(Object obj) {
        if (!(obj instanceof List)) return new ArrayList<String>();
        @SuppressWarnings("unchecked")
        List<Object> raw = (List<Object>) obj;
        List<String> out = new ArrayList<String>(Math.min(raw.size(), MAX_OPTIONS));
        for (Object elem : raw) {
            if (elem instanceof String) {
                out.add((String) elem);
            } else if (elem instanceof Number || elem instanceof Boolean) {
                out.add(String.valueOf(elem));
            }
            if (out.size() >= MAX_OPTIONS) break;
        }
        return out;
    }

    /** 应用内写入规范化：先基于未截断的 raw.stem/raw.options 计算指纹，再剥离选择题前缀并截断存储。 */
    private static Entry sanitizeForPut(Entry raw, long now) {
        if (raw == null) return null;
        String type = mapQuestionType(raw.type);
        if (!isCacheableType(type)) return null;

        String rawStem = raw.stem == null ? "" : raw.stem.trim();
        if (rawStem.isEmpty()) return null;

        String fp = raw.fp == null ? "" : raw.fp.trim();
        if (fp.isEmpty() || fp.length() > MAX_FP_LEN) {
            // 在截断 stem 之前计算规范指纹，确保 lookup(fingerprint(type, rawStem, rawOptions)) 必然命中
            fp = fingerprint(type, rawStem, raw.options);
        }

        String stem = trimAndTruncate(rawStem, MAX_STEM_LEN);
        boolean isChoice = "single".equals(type) || "multiple".equals(type);

        List<String> cleanOpts = new ArrayList<String>();
        if (raw.options != null) {
            for (String o : raw.options) {
                if (cleanOpts.size() >= MAX_OPTIONS) break;
                if (o == null) continue;
                String s = isChoice ? stripOptionPrefix(o) : o.trim();
                s = trimAndTruncate(s, MAX_OPTION_LEN);
                if (!s.isEmpty()) {
                    cleanOpts.add(s);
                }
            }
        }

        List<String> cleanAns = new ArrayList<String>();
        if (raw.answer != null) {
            for (String a : raw.answer) {
                if (cleanAns.size() >= MAX_OPTIONS) break;
                if (a == null) continue;
                String s = isChoice ? stripOptionPrefix(a) : a.trim();
                s = trimAndTruncate(s, MAX_OPTION_LEN);
                if (!s.isEmpty()) {
                    cleanAns.add(s);
                }
            }
        }
        if (cleanAns.isEmpty()) return null;

        Entry out = new Entry();
        out.fp = fp;
        out.type = type;
        out.stem = stem;
        out.options = cleanOpts;
        out.answer = cleanAns;
        out.confidence = clampConfidence(raw.confidence);
        out.hits = Math.max(0, raw.hits);
        out.updatedAt = raw.updatedAt > 0L ? raw.updatedAt : now;
        out.lastUsedAt = raw.lastUsedAt > 0L ? raw.lastUsedAt : out.updatedAt;
        return out;
    }

    /** 已剥离一次前缀的条目写入规范化：不重复执行 stripOptionPrefix，未提供 fp 时按已剥离选项计算规范指纹。 */
    private static Entry sanitizeNormalizedForPut(Entry raw, long now) {
        if (raw == null) return null;
        String type = mapQuestionType(raw.type);
        if (!isCacheableType(type)) return null;

        String rawStem = raw.stem == null ? "" : raw.stem.trim();
        if (rawStem.isEmpty()) return null;

        String fp = raw.fp == null ? "" : raw.fp.trim();
        if (fp.isEmpty() || fp.length() > MAX_FP_LEN) {
            fp = fingerprintWithoutStrip(type, rawStem, raw.options);
        }

        String stem = trimAndTruncate(rawStem, MAX_STEM_LEN);

        List<String> cleanOpts = new ArrayList<String>();
        if (raw.options != null) {
            for (String o : raw.options) {
                if (cleanOpts.size() >= MAX_OPTIONS) break;
                String s = trimAndTruncate(o, MAX_OPTION_LEN);
                if (!s.isEmpty()) {
                    cleanOpts.add(s);
                }
            }
        }

        List<String> cleanAns = new ArrayList<String>();
        if (raw.answer != null) {
            for (String a : raw.answer) {
                if (cleanAns.size() >= MAX_OPTIONS) break;
                String s = trimAndTruncate(a, MAX_OPTION_LEN);
                if (!s.isEmpty()) {
                    cleanAns.add(s);
                }
            }
        }
        if (cleanAns.isEmpty()) return null;

        Entry out = new Entry();
        out.fp = fp;
        out.type = type;
        out.stem = stem;
        out.options = cleanOpts;
        out.answer = cleanAns;
        out.confidence = clampConfidence(raw.confidence);
        out.hits = Math.max(0, raw.hits);
        out.updatedAt = raw.updatedAt > 0L ? raw.updatedAt : now;
        out.lastUsedAt = raw.lastUsedAt > 0L ? raw.lastUsedAt : out.updatedAt;
        return out;
    }

    /** 磁盘重载规范化：仅校验题型、非空与长度边界，不对已剥离的选项/答案重复执行 stripOptionPrefix。 */
    private static Entry sanitizeFromDisk(Entry raw, long now) {
        if (raw == null) return null;
        String type = mapQuestionType(raw.type);
        if (!isCacheableType(type)) return null;

        String stem = trimAndTruncate(raw.stem, MAX_STEM_LEN);
        if (stem.isEmpty()) return null;

        List<String> cleanOpts = new ArrayList<String>();
        if (raw.options != null) {
            for (String o : raw.options) {
                if (cleanOpts.size() >= MAX_OPTIONS) break;
                String s = trimAndTruncate(o, MAX_OPTION_LEN);
                if (!s.isEmpty()) {
                    cleanOpts.add(s);
                }
            }
        }

        List<String> cleanAns = new ArrayList<String>();
        if (raw.answer != null) {
            for (String a : raw.answer) {
                if (cleanAns.size() >= MAX_OPTIONS) break;
                String s = trimAndTruncate(a, MAX_OPTION_LEN);
                if (!s.isEmpty()) {
                    cleanAns.add(s);
                }
            }
        }
        if (cleanAns.isEmpty()) return null;

        String fp = raw.fp == null ? "" : raw.fp.trim();
        if (fp.isEmpty() || fp.length() > MAX_FP_LEN) {
            fp = fingerprint(type, stem, cleanOpts);
        }

        Entry out = new Entry();
        out.fp = fp;
        out.type = type;
        out.stem = stem;
        out.options = cleanOpts;
        out.answer = cleanAns;
        out.confidence = clampConfidence(raw.confidence);
        out.hits = Math.max(0, raw.hits);
        out.updatedAt = raw.updatedAt > 0L ? raw.updatedAt : now;
        out.lastUsedAt = raw.lastUsedAt > 0L ? raw.lastUsedAt : out.updatedAt;
        return out;
    }

    /** O(1) 内存流式检查字符串 UTF-8 字节长度是否超过上限（超限即提前退出，不分配大数组）。 */
    static boolean exceedsUtf8Bytes(String s, int maxBytes) {
        int len = s.length();
        if (len > maxBytes) return true;
        int bytes = 0;
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            if (c <= 0x7F) {
                bytes += 1;
            } else if (c <= 0x7FF) {
                bytes += 2;
            } else if (Character.isHighSurrogate(c)) {
                if (i + 1 < len && Character.isLowSurrogate(s.charAt(i + 1))) {
                    bytes += 4;
                    i++;
                } else {
                    bytes += 1;
                }
            } else if (Character.isLowSurrogate(c)) {
                bytes += 1;
            } else {
                bytes += 3;
            }
            if (bytes > maxBytes) return true;
        }
        return false;
    }

    private static Entry copyOf(Entry src) {
        Entry dst = new Entry();
        dst.fp = src.fp;
        dst.type = src.type;
        dst.stem = src.stem;
        dst.options = new ArrayList<String>(src.options);
        dst.answer = new ArrayList<String>(src.answer);
        dst.confidence = src.confidence;
        dst.hits = src.hits;
        dst.updatedAt = src.updatedAt;
        dst.lastUsedAt = src.lastUsedAt;
        return dst;
    }

    private static String sha256Hex32(String payload) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(payload.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(32);
            for (int i = 0; i < 16; i++) {
                int b = digest[i] & 0xff;
                sb.append(HEX[(b >>> 4) & 0xf]).append(HEX[b & 0xf]);
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    static double clampConfidence(double c) {
        if (Double.isNaN(c) || Double.isInfinite(c)) return 0.0;
        if (c < 0.0) return 0.0;
        if (c > 1.0) return 1.0;
        return c;
    }

    static String trimAndTruncate(String s, int maxLen) {
        if (s == null) return "";
        String t = s.trim();
        if (t.length() <= maxLen) return t;
        return t.substring(0, maxLen);
    }

    static String nonNull(String s) {
        return s == null ? "" : s;
    }

    /** 原子写 UTF-8 文本文件：写同目录 .tmp -> flush/sync/close -> renameTo（Windows 已存在时回退 delete+rename）。 */
    static void writeTextAtomic(File target, String content) throws IOException {
        if (target == null) return;
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        File tmp = new File(parent, target.getName() + ".tmp");
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        FileOutputStream fos = new FileOutputStream(tmp);
        boolean writeOk = false;
        try {
            fos.write(bytes);
            fos.flush();
            try {
                fos.getFD().sync();
            } catch (IOException ignored) {
                // 部分文件系统不支持 fsync，忽略即可
            }
            writeOk = true;
        } finally {
            try {
                fos.close();
            } finally {
                if (!writeOk) {
                    tmp.delete();
                }
            }
        }
        if (!tmp.renameTo(target)) {
            if (target.exists() && !target.delete()) {
                tmp.delete();
                throw new IOException("Failed to delete existing file: " + target);
            }
            if (!tmp.renameTo(target)) {
                tmp.delete();
                throw new IOException("Failed to rename temp file to: " + target);
            }
        }
    }

    /** 安全读取 UTF-8 文本文件，限制最大字节数并在 finally 中关闭流。 */
    static String readTextUtf8(File file, int maxBytes) {
        if (file == null || !file.exists() || !file.isFile()) return null;
        if (file.length() > maxBytes) return null;
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(file);
            ByteArrayOutputStream baos = new ByteArrayOutputStream((int) Math.min(file.length(), 65536));
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = fis.read(buf)) != -1) {
                total += n;
                if (total > maxBytes) return null;
                baos.write(buf, 0, n);
            }
            return new String(baos.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            return null;
        } finally {
            if (fis != null) {
                try {
                    fis.close();
                } catch (IOException ignored) {}
            }
        }
    }
}
