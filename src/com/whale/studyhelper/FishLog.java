package com.whale.studyhelper;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 摸鱼记录：按自然日存「打开过 App」与「大肥鱼替你看课时长」。
 *
 * 数据模型（JSON，存 Prefs 单 key）：
 *   {"v":1,"days":{"2026-12-18":{"s":1234,"o":1}}, ...}
 *   s = 当天看课秒数；o = 当天是否打开过（1/0）
 *
 * 纯 Java（只用 java.util），可 JVM 单测；时间可注入 nowMs 便于断言。
 */
final class FishLog {
    static final String KEY = "fish_log";
    private static final SimpleDateFormat DAY_FMT =
            new SimpleDateFormat("yyyy-MM-dd", Locale.US);

    private final Map<String, Day> days = new LinkedHashMap<String, Day>();

    static final class Day {
        long seconds;   // 看课秒数
        boolean opened; // 是否打开过
        Day() {}
        Day(long s, boolean o) { seconds = s; opened = o; }
    }

    FishLog() {}

    static String dayKey(long nowMs) {
        synchronized (DAY_FMT) {
            return DAY_FMT.format(new Date(nowMs));
        }
    }

    /** 标记某天打开过 App。 */
    void markOpened(long nowMs) {
        day(dayKey(nowMs)).opened = true;
    }

    /** 累加某天看课秒数（负数按 0）。 */
    void addWatchSeconds(long nowMs, long sec) {
        if (sec <= 0) return;
        day(dayKey(nowMs)).seconds += sec;
    }

    private Day day(String key) {
        Day d = days.get(key);
        if (d == null) { d = new Day(); days.put(key, d); }
        return d;
    }

    /** 某天看课分钟（向下取整）。 */
    int minutesOf(long nowMs) {
        Day d = days.get(dayKey(nowMs));
        return d == null ? 0 : (int) (d.seconds / 60);
    }

    /** 某天是否打开过。 */
    boolean openedOn(long nowMs) {
        Day d = days.get(dayKey(nowMs));
        return d != null && d.opened;
    }

    /** 某天是否使用过刷课功能（看课秒数 > 0）。 */
    boolean watchedOn(long nowMs) {
        Day d = days.get(dayKey(nowMs));
        return d != null && d.seconds > 0;
    }

    /** 累计看课小时（向下取整）。 */
    long totalHours() {
        long total = 0;
        for (Day d : days.values()) total += d.seconds;
        return total / 3600;
    }

    /** 累计看课分钟（总秒数 / 60）。 */
    long totalMinutes() {
        long total = 0;
        for (Day d : days.values()) total += d.seconds;
        return total / 60;
    }

    /** 累计打开天数。 */
    int openedDays() {
        int n = 0;
        for (Day d : days.values()) if (d.opened) n++;
        return n;
    }

    /** 最近 n 天（含今天）的每天分钟数，返回数组索引 0=最早，n-1=今天。 */
    int[] lastNDaysMinutes(long nowMs, int n) {
        int[] out = new int[n];
        Calendar c = Calendar.getInstance(Locale.US);
        c.setTimeInMillis(nowMs);
        // 归一到当天 0 点，避免跨夏令时/时区偏差
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        for (int i = n - 1; i >= 0; i--) {
            long dayMs = c.getTimeInMillis();
            out[i] = minutesOf(dayMs);
            c.add(Calendar.DATE, -1);
        }
        return out;
    }

    /**
     * 月历格子数据：返回该月 1 号是周几（0=周日）与天数。
     * year/month 为 Calendar 约定（month 从 0 起）。
     */
    static final class MonthLayout {
        final int firstWeekday; // 0=周日 … 6=周六
        final int daysInMonth;
        MonthLayout(int firstWeekday, int daysInMonth) {
            this.firstWeekday = firstWeekday; this.daysInMonth = daysInMonth;
        }
    }

    static MonthLayout monthLayout(int year, int month) {
        Calendar c = Calendar.getInstance(Locale.US);
        c.clear();
        c.set(year, month, 1);
        int first = c.get(Calendar.DAY_OF_WEEK) - 1; // Calendar.SUNDAY=1 → 0
        int days = c.getActualMaximum(Calendar.DAY_OF_MONTH);
        return new MonthLayout(first, days);
    }

    /** 某年某月某日的看课分钟（month 从 0 起）。 */
    int minutesOn(int year, int month, int day) {
        Calendar c = Calendar.getInstance(Locale.US);
        c.clear();
        c.set(year, month, day);
        Day d = days.get(dayKey(c.getTimeInMillis()));
        return d == null ? 0 : (int) (d.seconds / 60);
    }

    /** 某年某月某日是否打开过。 */
    boolean openedOn(int year, int month, int day) {
        Calendar c = Calendar.getInstance(Locale.US);
        c.clear();
        c.set(year, month, day);
        Day d = days.get(dayKey(c.getTimeInMillis()));
        return d != null && d.opened;
    }

    /** 序列化为紧凑 JSON（用 org.json 不可用时的纯手写，避免依赖）。 */
    String toJson() {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"v\":1,\"days\":{");
        boolean first = true;
        Iterator<Map.Entry<String, Day>> it = days.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Day> e = it.next();
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(e.getKey()).append("\":{\"s\":")
              .append(e.getValue().seconds).append(",\"o\":")
              .append(e.getValue().opened ? 1 : 0).append('}');
        }
        sb.append("}}");
        return sb.toString();
    }

    /** 从 JSON 反序列化；格式异常返回空记录，不抛错。 */
    static FishLog fromJson(String json) {
        FishLog log = new FishLog();
        if (json == null || json.length() < 8) return log;
        try {
            // 只解析我们写出的固定结构：{"v":1,"days":{"KEY":{"s":N,"o":M},...}}
            int d0 = json.indexOf("\"days\"");
            if (d0 < 0) return log;
            int obj0 = json.indexOf('{', d0 + 6);
            if (obj0 < 0) return log;
            int i = obj0 + 1;
            while (i < json.length()) {
                int q1 = json.indexOf('"', i);
                if (q1 < 0 || q1 >= json.length() - 1) break;
                int q2 = json.indexOf('"', q1 + 1);
                if (q2 < 0) break;
                String key = json.substring(q1 + 1, q2);
                // 找 {"s":N,"o":M}
                int sIdx = json.indexOf("\"s\":", q2);
                if (sIdx < 0) break;
                int sStart = sIdx + 4;
                int sEnd = sStart;
                while (sEnd < json.length() && Character.isDigit(json.charAt(sEnd))) sEnd++;
                long sec = Long.parseLong(json.substring(sStart, sEnd));
                int oIdx = json.indexOf("\"o\":", sEnd);
                boolean opened = false;
                if (oIdx >= 0 && oIdx + 4 < json.length() && json.charAt(oIdx + 4) == '1') opened = true;
                log.days.put(key, new Day(sec, opened));
                int nextQ = json.indexOf('"', oIdx + 4);
                if (nextQ < 0) break;
                i = nextQ;
            }
        } catch (Throwable t) {
            return new FishLog();
        }
        return log;
    }
}
