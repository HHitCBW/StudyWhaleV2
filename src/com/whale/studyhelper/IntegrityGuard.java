package com.whale.studyhelper;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Build;

import java.security.MessageDigest;

/**
 * 运行时完整性自检：
 * 1) 安装包签名证书 DER 的 SHA-256 必须与本次构建期绑定的签名证书（BuildCert.SHA256）一致，
 *    防止已发布的 APK 被第三方解包植入后门并用其他密钥二次重签名分发；
 * 2) 应用不可处于 debuggable 状态。
 *
 * 说明：BuildCert.SHA256 由 build.ps1 在构建时从当前签名 keystore 自动提取生成，
 * 因此官方 Release 构建会锁定官方私有证书，而开源开发者自编译或 CI 构建会自动锁定各自的签名证书。
 */
final class IntegrityGuard {
    private IntegrityGuard() {}

    static boolean verify(Context c) {
        if (c == null) return false;
        String expected = BuildCert.SHA256;
        if (expected == null || expected.length() != 64) return false;
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo pi = pm.getPackageInfo(c.getPackageName(), 0);
            if ((pi.applicationInfo.flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) return false;

            Signature[] sigs;
            if (Build.VERSION.SDK_INT >= 28) {
                SigningInfo si = pm.getPackageInfo(c.getPackageName(),
                        PackageManager.GET_SIGNING_CERTIFICATES).signingInfo;
                if (si == null) return false;
                sigs = si.getApkContentsSigners();
                if (sigs == null || sigs.length == 0) sigs = si.getSigningCertificateHistory();
                if (sigs == null || sigs.length == 0) return false;
                for (Signature s : sigs) {
                    if (!expected.equalsIgnoreCase(sha256(s.toByteArray()))) return false;
                }
                return true;
            } else {
                sigs = pm.getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNATURES).signatures;
                if (sigs == null || sigs.length != 1) return false;
                return expected.equalsIgnoreCase(sha256(sigs[0].toByteArray()));
            }
        } catch (Throwable t) {
            return false;
        }
    }

    private static String sha256(byte[] data) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder sb = new StringBuilder(d.length * 2);
        for (byte b : d) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
