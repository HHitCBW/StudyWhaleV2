package com.whale.studyhelper;

import java.util.Arrays;

/** ChaoxingModels 纯 JVM 单元测试（不依赖 Android 运行时 org.json 实现）。 */
public class ChaoxingModelsTest {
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
        ChaoxingModels.Course c = new ChaoxingModels.Course();
        c.title = "高等数学";
        c.courseId = "101";
        c.clazzId = "202";
        c.cpi = "303";
        check("course key", "101|202".equals(c.key()));

        ChaoxingModels.Chapter ch1 = new ChaoxingModels.Chapter();
        ch1.id = "10"; ch1.finished = true; ch1.unlock = false;
        ChaoxingModels.Chapter ch2 = new ChaoxingModels.Chapter();
        ch2.id = "11"; ch2.finished = false; ch2.unlock = true;
        ChaoxingModels.Chapter ch3 = new ChaoxingModels.Chapter();
        ch3.id = "12"; ch3.title = "第三章"; ch3.finished = false; ch3.unlock = false;
        ch3.href = "https://mooc1.chaoxing.com/mycourse/studentstudy?chapterId=99&courseId=101";

        ChaoxingModels.Chapter picked = ChaoxingModels.pickStartChapter(Arrays.asList(ch1, ch2, ch3));
        check("pickStartChapter skips finished & locked", picked != null && "12".equals(picked.id));
        check("pickStartChapter returns null when all done", ChaoxingModels.pickStartChapter(Arrays.asList(ch1, ch2)) == null);

        // buildStudyUrl: knowledge/cards 专属 enc
        String u1 = ChaoxingModels.buildStudyUrl(c, ch3, "cardsEnc777", "12", "");
        check("buildStudyUrl cards enc uses mooc1", u1.startsWith("https://mooc1.chaoxing.com/mycourse/studentstudy?"));
        check("buildStudyUrl cards enc contains enc", u1.contains("enc=cardsEnc777"));
        check("buildStudyUrl cards enc contains chapterId", u1.contains("chapterId=12"));
        check("buildStudyUrl cards enc contains mooc2", u1.contains("mooc2=1"));

        // buildStudyUrl: 替换旧 href 里的 chapterId 并补 enc
        String u2 = ChaoxingModels.buildStudyUrl(c, ch3, "fallbackEnc", "", "");
        check("buildStudyUrl replaces chapterId", u2.contains("chapterId=12") && !u2.contains("chapterId=99"));
        check("buildStudyUrl appends enc & mooc2", u2.contains("enc=fallbackEnc") && u2.contains("mooc2=1"));

        // buildStudyUrl: http 升级 https
        ChaoxingModels.Chapter chHttp = new ChaoxingModels.Chapter();
        chHttp.id = "15";
        chHttp.href = "http://mooc1.chaoxing.com/mycourse/studentstudy?chapterId=15&enc=e1";
        String u3 = ChaoxingModels.buildStudyUrl(c, chHttp, "", "", "");
        check("buildStudyUrl upgrades http to https", u3.startsWith("https://") && u3.contains("mooc2=1"));

        // isLoginUrl & jsEscape
        check("isLoginUrl passport2", ChaoxingModels.isLoginUrl("https://passport2.chaoxing.com/login"));
        check("isLoginUrl sso", ChaoxingModels.isLoginUrl("https://sso.chaoxing.com/auth"));
        check("isLoginUrl false on mooc1", !ChaoxingModels.isLoginUrl("https://mooc1.chaoxing.com/mycourse/studentstudy"));
        check("jsEscape quotes", "a\\'b".equals(ChaoxingModels.jsEscape("a'b")));
        check("jsEscape newline stripped", "ab".equals(ChaoxingModels.jsEscape("a\nb\r")));

        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }
}
