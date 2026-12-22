package com.whale.studyhelper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 学习通领域模型、JSON 解析与学习入口 URL 构造器（纯 Java，无 Android UI 依赖，可独立 JVM 单测）。
 */
final class ChaoxingModels {
    private ChaoxingModels() {}

    static final class Course {
        String title = "";
        String teacher = "";
        String courseId = "";
        String clazzId = "";
        String cpi = "";
        String entryHref = "";

        String key() { return courseId + "|" + clazzId; }
    }

    static final class Chapter {
        String id = "";
        String title = "";
        String href = "";
        boolean finished = false;
        boolean unlock = false;
    }

    static final class CourseParseResult {
        final List<Course> courses = new ArrayList<Course>();
        String error = "";
    }

    static final class ChapterParseResult {
        final List<Chapter> chapters = new ArrayList<Chapter>();
        Chapter startChapter = null;
        int finishedCount = 0;
        String entryHref = "";
        String enc = "";
        String error = "";
    }

    static boolean isLoginUrl(String url) {
        if (url == null) return false;
        return url.contains("passport2.chaoxing.com") || url.contains("passport.chaoxing.com")
                || url.contains("sso.chaoxing.com") || url.contains("/login?fid=");
    }

    static String jsEscape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "").replace("\r", "");
    }

    static CourseParseResult parseCourses(String json) {
        CourseParseResult res = new CourseParseResult();
        if (json == null || json.trim().isEmpty()) return res;
        try {
            String t = json.trim();
            if (t.startsWith("{")) {
                JSONObject o = new JSONObject(t);
                if (o.has("error")) {
                    res.error = o.optString("error", "未知错误");
                    return res;
                }
            }
            JSONArray arr = new JSONArray(t);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Course c = new Course();
                c.title = o.optString("title", "").trim();
                c.teacher = o.optString("teacher", "").trim();
                c.courseId = o.optString("courseId", "").trim();
                c.clazzId = o.optString("clazzId", "").trim();
                c.cpi = o.optString("cpi", "").trim();
                c.entryHref = o.optString("href", "").trim();
                if (!c.courseId.isEmpty() && !c.clazzId.isEmpty()) res.courses.add(c);
            }
        } catch (Throwable t) {
            res.error = t.getClass().getSimpleName();
        }
        return res;
    }

    static ChapterParseResult parseChapters(String json) {
        ChapterParseResult res = new ChapterParseResult();
        if (json == null || json.trim().isEmpty()) return res;
        try {
            JSONObject root = new JSONObject(json.trim());
            if (root.has("error")) {
                res.error = root.optString("error", "未知错误");
                return res;
            }
            res.entryHref = root.optString("entry_href", "").trim();
            res.enc = root.optString("enc", "").trim();
            JSONArray arr = root.optJSONArray("points");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    Chapter ch = new Chapter();
                    ch.id = o.optString("id", "").trim();
                    ch.title = o.optString("title", "").trim();
                    ch.href = o.optString("href", "").trim();
                    ch.finished = o.optBoolean("finished", false);
                    ch.unlock = o.optBoolean("unlock", false);
                    if (ch.id.isEmpty()) continue;
                    if (ch.finished) res.finishedCount++;
                    res.chapters.add(ch);
                }
            }
            res.startChapter = pickStartChapter(res.chapters);
        } catch (Throwable t) {
            res.error = t.getClass().getSimpleName();
        }
        return res;
    }

    /** 挑选首个未完成且未锁定的章节作为起始章节（纯 Java，可直接 JVM 单测）。 */
    static Chapter pickStartChapter(List<Chapter> chapters) {
        if (chapters == null) return null;
        for (Chapter ch : chapters) {
            if (ch != null && !ch.finished && !ch.unlock) return ch;
        }
        return null;
    }

    private static String urlEnc(String s) {
        if (s == null) return "";
        try {
            return URLEncoder.encode(s, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (Throwable t) {
            return s;
        }
    }

    /** 构造带 enc 与 mooc2=1 的标准学习通章节学习页 HTTPS 地址。 */
    static String buildStudyUrl(Course c, Chapter ch, String chapterEnc, String chapterEncFor, String chapterEntryHref) {
        if (c == null || ch == null) return "";
        String url = "";
        String id = ch.id == null ? "" : ch.id;
        boolean forThisChapter = chapterEnc != null && !chapterEnc.isEmpty()
                && chapterEncFor != null && chapterEncFor.equals(id);
        if (forThisChapter) {
            return "https://mooc1.chaoxing.com/mycourse/studentstudy?chapterId=" + urlEnc(id)
                    + "&courseId=" + urlEnc(c.courseId)
                    + "&clazzid=" + urlEnc(c.clazzId)
                    + "&cpi=" + urlEnc(c.cpi)
                    + "&enc=" + urlEnc(chapterEnc)
                    + "&mooc2=1";
        }
        if (ch.href != null && !ch.href.isEmpty() && ch.href.contains("studentstudy")) {
            url = ch.href.replaceAll("([?&]chapterId=)\\d+", "$1" + id);
        } else if (chapterEntryHref != null && !chapterEntryHref.isEmpty()) {
            url = chapterEntryHref;
            if (url.contains("chapterId=")) {
                url = url.replaceAll("([?&]chapterId=)\\d+", "$1" + id);
            } else if (url.contains("knowledgeid=")) {
                url = url.replaceAll("([?&]knowledgeid=)\\d+", "$1" + id);
            } else {
                url += (url.contains("?") ? "&" : "?") + "chapterId=" + urlEnc(id);
            }
        }
        if (url.isEmpty()) {
            url = "https://mooc1.chaoxing.com/mycourse/studentstudy?chapterId=" + urlEnc(id)
                    + "&courseId=" + urlEnc(c.courseId)
                    + "&clazzid=" + urlEnc(c.clazzId)
                    + "&cpi=" + urlEnc(c.cpi);
        }
        if (!CardsEnc.hasEnc(url) && chapterEnc != null && !chapterEnc.isEmpty()) {
            url = CardsEnc.setEnc(url, chapterEnc);
        }
        if (!url.contains("mooc2=1")) {
            url += (url.contains("?") ? "&" : "?") + "mooc2=1";
        }
        if (url.startsWith("http://")) url = "https://" + url.substring(7);
        return url;
    }
}
