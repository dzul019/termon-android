package com.ilmi.termon.security;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Build;
import android.util.Base64;
import com.ilmi.termon.BuildConfig;
import com.ilmi.termon.Logger;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

@SuppressLint("InlinedApi")
public class SignatureChecker {
    private static volatile boolean isValid = false;
    private static volatile boolean verified = false;

    private static String getExpectedHash() {
        try {
            Field f = BuildConfig.class.getField("EXPECTED_SIG_HASH");
            Object val = f.get(null);
            if (val instanceof String) {
                String s = ((String) val).trim();
                if (!s.isEmpty() && !"YOUR_SIGNATURE_HASH_HERE".equals(s)) {
                    return s;
                }
            }
        } catch (Throwable ignored) {}
        return "";
    }

    @SuppressWarnings("deprecation")
    public static boolean verify(Context context) {
        if (verified) return isValid;
        if (context == null) return false;
        String expectedHash = getExpectedHash();
        if (expectedHash.isEmpty()) {
            if (BuildConfig.DEBUG) {
                isValid = true;
                verified = true;
                return true;
            }
            isValid = false;
            verified = true;
            Logger.add("Signature check failed: EXPECTED_SIG_HASH not configured in release");
            return false;
        }
        try {
            PackageManager pm = context.getPackageManager();
            Signature activeSignature = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageInfo packageInfo = pm.getPackageInfo(
                    context.getPackageName(),
                    PackageManager.GET_SIGNING_CERTIFICATES
                );
                SigningInfo signingInfo = packageInfo.signingInfo;
                if (signingInfo == null || signingInfo.hasMultipleSigners()) {
                    Logger.add("Signature check failed: missing signingInfo or multiple signers rejected");
                    isValid = false;
                    verified = true;
                    return false;
                }
                Signature[] history = signingInfo.getSigningCertificateHistory();
                if (history != null && history.length > 0) {
                    activeSignature = history[history.length - 1];
                }
            } else {
                PackageInfo packageInfo = pm.getPackageInfo(
                    context.getPackageName(),
                    PackageManager.GET_SIGNATURES
                );
                Signature[] signatures = packageInfo.signatures;
                if (signatures == null || signatures.length != 1) {
                    Logger.add("Signature check failed: multiple or missing signers rejected");
                    isValid = false;
                    verified = true;
                    return false;
                }
                activeSignature = signatures[0];
            }

            if (activeSignature != null) {
                byte[] digest = calculateDigest(activeSignature.toByteArray());
                String signatureB64 = digest != null ? Base64.encodeToString(digest, Base64.NO_WRAP) : "";
                String signatureHex = digest != null ? toHexLower(digest) : "";
                String normalizedExpectedHex = expectedHash.replace(":", "").toLowerCase(java.util.Locale.US);
                boolean matchedB64 = !signatureB64.isEmpty()
                    && MessageDigest.isEqual(
                        signatureB64.getBytes(StandardCharsets.UTF_8),
                        expectedHash.getBytes(StandardCharsets.UTF_8)
                    );
                boolean matchedHex = !signatureHex.isEmpty()
                    && MessageDigest.isEqual(
                        signatureHex.getBytes(StandardCharsets.UTF_8),
                        normalizedExpectedHex.getBytes(StandardCharsets.UTF_8)
                    );
                boolean matched = matchedB64 || matchedHex;
                isValid = matched;
                if (!matched) {
                    Logger.add("Signature MISMATCH! Expected=" + expectedHash + " Actual=" + signatureB64);
                }
                verified = true;
                return isValid;
            }
        } catch (Exception e) {
            Logger.add("Signature verification error: " + e.getMessage());
        }
        isValid = false;
        verified = true;
        return false;
    }

    private static byte[] calculateDigest(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return md.digest(data);
        } catch (NoSuchAlgorithmException e) {
            return null;
        }
    }

    private static String toHexLower(byte[] bytes) {
        char[] hex = "0123456789abcdef".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = hex[v >>> 4];
            out[i * 2 + 1] = hex[v & 0x0F];
        }
        return new String(out);
    }

    public static boolean isAppValid() {
        return isValid;
    }
}
