package com.whale.studyhelper;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 低置信度 / 主观题待复核队列持久化存储（纯 Java，基于 MiniJson 与原子文件落盘）。
 *
 * <p>支持按题目指纹 {@code fp} 去重更新、安全字段截断、FIFO 上限淘汰（默认 300 条）与损坏容错。
 */
final class ReviewQueueStore {
    static final int MAX_ITEMS = 300;

    private static final int SCHEMA_VERSION = 1;
    private static final int MAX_ID_LEN = 64;
    private static final int MAX_FP_LEN = 64;
    private static final int MAX_TITLE_LEN = 200;
    private static final int MAX_TYPE_LEN = 32;
    private static final int MAX_ANSWER_LEN = 1000;
    private static final int MAX_NOTE_LEN = 2000;
    private static final int MAX_REASON_LEN = 200;
    private static final int MAX_DISK_BYTES = 16 * 1024 * 1024;

    static final class QueryResult {
        final int totalAll;
        final int totalMatched;
        final List<ReviewItem> items;

        QueryResult(int totalAll, int totalMatched, List<ReviewItem> items) {
            this.totalAll = totalAll;
            this.totalMatched = totalMatched;
            this.items = items;
        }
    }

    static final class ReviewItem {
        String id = "";
        String fp = "";
        String courseTitle = "";
        String chapterTitle = "";
        String type = "";
        String stem = "";
        List<String> options = new ArrayList<String>();
        String aiAnswer = "";
        String userNote = "";
        double confidence = 0.0;
        String reason = "";
        long createdAt = 0L;

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("id", QuizCacheStore.nonNull(id));
            m.put("fp", QuizCacheStore.nonNull(fp));
            m.put("courseTitle", QuizCacheStore.nonNull(courseTitle));
            m.put("chapterTitle", QuizCacheStore.nonNull(chapterTitle));
            m.put("type", QuizCacheStore.nonNull(type));
            m.put("stem", QuizCacheStore.nonNull(stem));
            m.put("options", options == null ? Collections.<String>emptyList() : new ArrayList<String>(options));
            m.put("aiAnswer", QuizCacheStore.nonNull(aiAnswer));
            m.put("userNote", QuizCacheStore.nonNull(userNote));
            m.put("confidence", Double.valueOf(QuizCacheStore.clampConfidence(confidence)));
            m.put("reason", QuizCacheStore.nonNull(reason));
            m.put("createdAt", Long.valueOf(createdAt));
            return m;
        }
    }

    private static final Object SHARED_LOCK = new Object();
    private static File sharedDir = null;
    private static ReviewQueueStore sharedInstance = null;

    private final File file;
    private final int maxItems;
    private final List<ReviewItem> items = new ArrayList<ReviewItem>();
    private long idSeq = 0L;
    private long version = 1L;

    /** 获取应用进程内共享的待复核队列单例，避免 Activity 与 Service 各自持有副本导致覆盖或 .tmp 竞态。 */
    static ReviewQueueStore shared(Context ctx) {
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
            sharedInstance = new ReviewQueueStore(new File(dir, "review_queue.json"));
            return sharedInstance;
        }
    }

    ReviewQueueStore(File file) {
        this(file, MAX_ITEMS);
    }

    ReviewQueueStore(File file, int maxItems) {
        this.file = file;
        this.maxItems = Math.max(1, maxItems);
        loadFromDisk();
    }

    synchronized long version() {
        return version;
    }

    synchronized boolean addOrUpdate(ReviewItem raw) {
        long now = System.currentTimeMillis();
        ReviewItem clean = sanitizeItem(raw, now);
        if (clean == null) return false;

        int existingIdx = -1;
        if (!clean.fp.isEmpty()) {
            existingIdx = indexByFp(clean.fp);
        }
        if (existingIdx < 0 && !clean.id.isEmpty()) {
            existingIdx = indexById(clean.id);
        }

        if (existingIdx >= 0) {
            ReviewItem old = items.remove(existingIdx);
            // 按 fp 去重更新时优先保留原有 id 与用户已写的个人笔记，避免前端已绑定的卡片 id 或笔记丢失
            if (clean.id.isEmpty() || (!clean.fp.isEmpty() && clean.fp.equals(old.fp))) {
                clean.id = old.id;
            }
            if (clean.userNote.isEmpty() && !old.userNote.isEmpty()) {
                clean.userNote = old.userNote;
            }
            items.add(clean);
        } else {
            if (clean.id.isEmpty()) {
                clean.id = nextId(now);
            }
            items.add(clean);
        }

        evictIfNeeded();
        version++;
        persist();
        return true;
    }

    synchronized List<ReviewItem> listAll() {
        List<ReviewItem> out = new ArrayList<ReviewItem>(items.size());
        // 记录原始插入序以便同 createdAt 时较晚插入的排前面
        final Map<String, Integer> order = new LinkedHashMap<String, Integer>(items.size());
        for (int i = 0; i < items.size(); i++) {
            ReviewItem copy = copyOf(items.get(i));
            out.add(copy);
            order.put(copy.id, Integer.valueOf(i));
        }
        Collections.sort(out, new Comparator<ReviewItem>() {
            @Override
            public int compare(ReviewItem a, ReviewItem b) {
                int cmp = Long.compare(b.createdAt, a.createdAt);
                if (cmp != 0) return cmp;
                Integer ia = order.get(a.id);
                Integer ib = order.get(b.id);
                return Integer.compare(ib == null ? 0 : ib.intValue(), ia == null ? 0 : ia.intValue());
            }
        });
        return out;
    }

    synchronized ReviewItem getById(String id) {
        if (id == null) return null;
        String key = id.trim();
        if (key.isEmpty()) return null;
        int idx = indexById(key);
        if (idx < 0) return null;
        return copyOf(items.get(idx));
    }

    /** 保存个人修订笔记（不写入客观题库，也不从待复核队列移除，重启后可找回原文）。 */
    synchronized boolean updateNote(String id, String note) {
        if (id == null) return false;
        String key = id.trim();
        if (key.isEmpty()) return false;
        int idx = indexById(key);
        if (idx < 0) return false;
        String cleanNote = QuizCacheStore.trimAndTruncate(note, MAX_NOTE_LEN);
        if (cleanNote.isEmpty()) return false;
        items.get(idx).userNote = cleanNote;
        version++;
        persist();
        return true;
    }

    /**
     * 在完整队列（最多 300 条，新到旧排序）中按关键词和题型筛选并分页返回，
     * 解决旧版固定只下发前 120 条导致早期条目无法直接查找的问题。
     */
    synchronized QueryResult query(String keyword, String typeFilter, int limit) {
        List<ReviewItem> ordered = listAll();
        int totalAll = ordered.size();
        String q = keyword == null ? "" : keyword.trim().toLowerCase(java.util.Locale.ROOT);
        String tf = typeFilter == null ? "all" : typeFilter.trim().toLowerCase(java.util.Locale.ROOT);
        int cap = limit <= 0 ? totalAll : Math.min(limit, MAX_ITEMS);

        List<ReviewItem> matched = new ArrayList<ReviewItem>();
        int totalMatched = 0;
        for (ReviewItem it : ordered) {
            if (it == null) continue;
            if (!matchesTypeFilter(it, tf)) continue;
            if (!q.isEmpty() && !matchesKeyword(it, q)) continue;
            totalMatched++;
            if (matched.size() < cap) {
                matched.add(it);
            }
        }
        return new QueryResult(totalAll, totalMatched, matched);
    }

    private static boolean matchesTypeFilter(ReviewItem it, String tf) {
        if (tf.isEmpty() || "all".equals(tf)) return true;
        String sem = QuizCacheStore.mapQuestionType(it.type);
        boolean cacheable = QuizCacheStore.isCacheableType(sem);
        if ("objective".equals(tf)) return cacheable;
        if ("subjective".equals(tf)) return !cacheable;
        return sem.equals(tf) || it.type.toLowerCase(java.util.Locale.ROOT).equals(tf);
    }

    private static boolean matchesKeyword(ReviewItem it, String q) {
        if (it.stem != null && it.stem.toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
        if (it.courseTitle != null && it.courseTitle.toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
        if (it.chapterTitle != null && it.chapterTitle.toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
        if (it.aiAnswer != null && it.aiAnswer.toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
        if (it.userNote != null && it.userNote.toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
        return it.reason != null && it.reason.toLowerCase(java.util.Locale.ROOT).contains(q);
    }

    synchronized boolean resolve(String id) {
        if (id == null) return false;
        String key = id.trim();
        if (key.isEmpty()) return false;
        int idx = indexById(key);
        if (idx < 0) return false;
        items.remove(idx);
        version++;
        persist();
        return true;
    }

    synchronized void clear() {
        items.clear();
        version++;
        persist();
    }

    synchronized int size() {
        return items.size();
    }

    synchronized String toListJson() {
        List<ReviewItem> ordered = listAll();
        List<Object> arr = new ArrayList<Object>(ordered.size());
        for (ReviewItem it : ordered) {
            arr.add(it.toMap());
        }
        return MiniJson.stringify(arr);
    }

    private void loadFromDisk() {
        items.clear();
        String raw = QuizCacheStore.readTextUtf8(file, MAX_DISK_BYTES);
        if (raw == null || raw.trim().isEmpty()) return;
        try {
            Object parsed = MiniJson.parse(raw);
            List<Object> arr;
            if (parsed instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> root = (Map<String, Object>) parsed;
                arr = MiniJson.asList(root, "items");
            } else if (parsed instanceof List) {
                @SuppressWarnings("unchecked")
                List<Object> list = (List<Object>) parsed;
                arr = list;
            } else {
                return;
            }
            long now = System.currentTimeMillis();
            for (Object elem : arr) {
                if (!(elem instanceof Map)) continue;
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) elem;
                ReviewItem clean = sanitizeItem(parseItemFromMap(m), now);
                if (clean == null) continue;
                if (clean.id.isEmpty()) {
                    clean.id = nextId(now);
                }
                if (!clean.fp.isEmpty() && indexByFp(clean.fp) >= 0) continue;
                if (indexById(clean.id) >= 0) continue;
                items.add(clean);
            }
            evictIfNeeded();
        } catch (Throwable ignored) {
            // 损坏文件容错为空队列
            items.clear();
        }
    }

    private void persist() {
        if (file == null) return;
        Map<String, Object> root = new LinkedHashMap<String, Object>();
        root.put("schemaVersion", Integer.valueOf(SCHEMA_VERSION));
        List<Object> arr = new ArrayList<Object>(items.size());
        for (ReviewItem it : items) {
            arr.add(it.toMap());
        }
        root.put("items", arr);
        try {
            QuizCacheStore.writeTextAtomic(file, MiniJson.stringify(root));
        } catch (IOException ignored) {
            // 落盘失败不破坏内存状态
        }
    }

    private void evictIfNeeded() {
        while (items.size() > maxItems) {
            int oldestIdx = 0;
            long oldestTs = items.get(0).createdAt;
            for (int i = 1; i < items.size(); i++) {
                long ts = items.get(i).createdAt;
                if (ts < oldestTs) {
                    oldestTs = ts;
                    oldestIdx = i;
                }
            }
            items.remove(oldestIdx);
        }
    }

    private int indexByFp(String fp) {
        for (int i = 0; i < items.size(); i++) {
            if (fp.equals(items.get(i).fp)) return i;
        }
        return -1;
    }

    private int indexById(String id) {
        for (int i = 0; i < items.size(); i++) {
            if (id.equals(items.get(i).id)) return i;
        }
        return -1;
    }

    private String nextId(long now) {
        idSeq++;
        String candidate = "rv_" + now + "_" + idSeq;
        while (indexById(candidate) >= 0) {
            idSeq++;
            candidate = "rv_" + now + "_" + idSeq;
        }
        return candidate;
    }

    private static ReviewItem parseItemFromMap(Map<String, Object> m) {
        if (m == null) return null;
        ReviewItem it = new ReviewItem();
        it.id = MiniJson.asString(m, "id", "");
        it.fp = MiniJson.asString(m, "fp", "");
        it.courseTitle = MiniJson.asString(m, "courseTitle", "");
        it.chapterTitle = MiniJson.asString(m, "chapterTitle", "");
        it.type = MiniJson.asString(m, "type", "");
        it.stem = MiniJson.asString(m, "stem", "");
        List<Object> rawOpts = MiniJson.asList(m, "options");
        List<String> opts = new ArrayList<String>(Math.min(rawOpts.size(), QuizCacheStore.MAX_OPTIONS));
        for (Object o : rawOpts) {
            if (o instanceof String) {
                opts.add((String) o);
            } else if (o instanceof Number || o instanceof Boolean) {
                opts.add(String.valueOf(o));
            }
            if (opts.size() >= QuizCacheStore.MAX_OPTIONS) break;
        }
        it.options = opts;
        it.aiAnswer = MiniJson.asString(m, "aiAnswer", "");
        it.userNote = MiniJson.asString(m, "userNote", "");
        it.confidence = MiniJson.asDouble(m, "confidence", 0.0);
        it.reason = MiniJson.asString(m, "reason", "");
        it.createdAt = MiniJson.asLong(m, "createdAt", 0L);
        return it;
    }

    private static ReviewItem sanitizeItem(ReviewItem raw, long now) {
        if (raw == null) return null;
        String stem = QuizCacheStore.trimAndTruncate(raw.stem, QuizCacheStore.MAX_STEM_LEN);
        if (stem.isEmpty()) return null;

        String mappedType = QuizCacheStore.mapQuestionType(raw.type);
        String finalType = mappedType.isEmpty()
                ? QuizCacheStore.trimAndTruncate(raw.type, MAX_TYPE_LEN)
                : mappedType;

        List<String> cleanOpts = new ArrayList<String>();
        if (raw.options != null) {
            for (String o : raw.options) {
                if (cleanOpts.size() >= QuizCacheStore.MAX_OPTIONS) break;
                String s = QuizCacheStore.trimAndTruncate(o, QuizCacheStore.MAX_OPTION_LEN);
                if (!s.isEmpty()) {
                    cleanOpts.add(s);
                }
            }
        }

        ReviewItem out = new ReviewItem();
        out.id = QuizCacheStore.trimAndTruncate(raw.id, MAX_ID_LEN);
        out.fp = QuizCacheStore.trimAndTruncate(raw.fp, MAX_FP_LEN);
        out.courseTitle = QuizCacheStore.trimAndTruncate(raw.courseTitle, MAX_TITLE_LEN);
        out.chapterTitle = QuizCacheStore.trimAndTruncate(raw.chapterTitle, MAX_TITLE_LEN);
        out.type = finalType;
        out.stem = stem;
        out.options = cleanOpts;
        out.aiAnswer = QuizCacheStore.trimAndTruncate(raw.aiAnswer, MAX_ANSWER_LEN);
        out.userNote = QuizCacheStore.trimAndTruncate(raw.userNote, MAX_NOTE_LEN);
        out.confidence = QuizCacheStore.clampConfidence(raw.confidence);
        out.reason = QuizCacheStore.trimAndTruncate(raw.reason, MAX_REASON_LEN);
        out.createdAt = raw.createdAt > 0L ? raw.createdAt : now;
        return out;
    }

    private static ReviewItem copyOf(ReviewItem src) {
        ReviewItem dst = new ReviewItem();
        dst.id = src.id;
        dst.fp = src.fp;
        dst.courseTitle = src.courseTitle;
        dst.chapterTitle = src.chapterTitle;
        dst.type = src.type;
        dst.stem = src.stem;
        dst.options = new ArrayList<String>(src.options);
        dst.aiAnswer = src.aiAnswer;
        dst.userNote = src.userNote;
        dst.confidence = src.confidence;
        dst.reason = src.reason;
        dst.createdAt = src.createdAt;
        return dst;
    }
}
