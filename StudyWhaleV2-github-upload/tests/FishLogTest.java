package com.whale.studyhelper;

/** 摸鱼记录单测：日期归组、JSON 往返、最近 7 天排列。 */
public class FishLogTest {
    static int passed = 0, failed = 0;

    static void check(String name, boolean cond, String detail) {
        if (cond) { passed++; }
        else { failed++; System.out.println("FAIL " + name + " -> " + detail); }
    }

    public static void main(String[] args) {
        // 2026-06-15 12:00 UTC 前后，跨日边界
        long d1 = 1781520000000L; // 某天
        long day = 86400000L;

        FishLog log = new FishLog();
        check("empty minutes", log.minutesOf(d1) == 0, "");
        check("empty opened", !log.openedOn(d1), "");
        check("empty hours", log.totalHours() == 0, "");

        log.markOpened(d1);
        check("opened marked", log.openedOn(d1), "");
        check("opened different day not marked", !log.openedOn(d1 + day), "");

        log.addWatchSeconds(d1, 30 * 60);
        check("minutes 30", log.minutesOf(d1) == 30, "" + log.minutesOf(d1));
        log.addWatchSeconds(d1, 90 * 60);
        check("minutes accumulate 120", log.minutesOf(d1) == 120, "" + log.minutesOf(d1));
        log.addWatchSeconds(d1 + day, 2 * 3600);
        check("other day minutes", log.minutesOf(d1 + day) == 120, "" + log.minutesOf(d1 + day));
        check("total hours 4", log.totalHours() == 4, "" + log.totalHours());
        check("opened days 1", log.openedDays() == 1, "" + log.openedDays());

        // 负数忽略
        log.addWatchSeconds(d1, -9999);
        check("negative ignored", log.minutesOf(d1) == 120, "" + log.minutesOf(d1));

        // JSON 往返
        String json = log.toJson();
        check("json has v", json.contains("\"v\":1"), json);
        FishLog back = FishLog.fromJson(json);
        check("roundtrip minutes d1", back.minutesOf(d1) == 120, "" + back.minutesOf(d1));
        check("roundtrip minutes d2", back.minutesOf(d1 + day) == 120, "" + back.minutesOf(d1 + day));
        check("roundtrip opened", back.openedOn(d1), "");
        check("roundtrip total hours", back.totalHours() == 4, "" + back.totalHours());

        // 异常 JSON 不抛错
        check("bad json -> empty", FishLog.fromJson("{bad").minutesOf(d1) == 0, "");
        check("null json -> empty", FishLog.fromJson(null).totalMinutes() == 0, "");

        // 最近 7 天数组：索引 0 最早、6 是今天
        FishLog l7 = new FishLog();
        for (int i = 6; i >= 0; i--) l7.addWatchSeconds(d1 - i * day, (i + 1) * 60L);
        int[] arr = l7.lastNDaysMinutes(d1, 7);
        check("7day len", arr.length == 7, "" + arr.length);
        check("7day last=today", arr[6] == 1, "arr[6]=" + arr[6]);
        check("7day first=7daysago", arr[0] == 7, "arr[0]=" + arr[0]);
        check("7day ascending", arr[0] > arr[6], "");

        // 月历布局：2026-06-01 是周一 → firstWeekday=1（0=周日）；6 月 30 天
        FishLog.MonthLayout ml = FishLog.monthLayout(2026, 5);
        check("month 2026-06 firstWeekday=1(Mon)", ml.firstWeekday == 1, "" + ml.firstWeekday);
        check("month 2026-06 days=30", ml.daysInMonth == 30, "" + ml.daysInMonth);
        // 2026-02 非闰年 28 天
        check("month 2026-02 days=28", FishLog.monthLayout(2026, 1).daysInMonth == 28, "");
        // 2024-02 闰年 29 天
        check("month 2024-02 days=29", FishLog.monthLayout(2024, 1).daysInMonth == 29, "");

        // minutesOn / openedOn（用注入的具体日期）
        FishLog cal = new FishLog();
        long jun15 = 1781520000000L; // 与 d1 同日附近；用 dayKey 对齐
        String key = FishLog.dayKey(jun15);
        cal.addWatchSeconds(jun15, 45 * 60);
        cal.markOpened(jun15);
        java.util.Calendar cc = java.util.Calendar.getInstance(java.util.Locale.US);
        cc.setTimeInMillis(jun15);
        int y = cc.get(java.util.Calendar.YEAR);
        int m = cc.get(java.util.Calendar.MONTH);
        int dd = cc.get(java.util.Calendar.DAY_OF_MONTH);
        check("minutesOn specific day", cal.minutesOn(y, m, dd) == 45, "y=" + y + " m=" + m + " d=" + dd + " key=" + key);
        check("openedOn specific day", cal.openedOn(y, m, dd), "");
        check("minutesOn other day 0", cal.minutesOn(y, m, dd + 1) == 0, "");

        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }
}
