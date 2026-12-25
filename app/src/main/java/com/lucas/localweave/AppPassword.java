package com.lucas.localweave;

import android.util.Base64;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.spec.InvalidKeySpecException;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * 应用密码：指纹不可用时用于解锁。
 *
 * <p>只保存 PBKDF2 派生值与随机盐，不保存明文。API 26+ 使用
 * PBKDF2WithHmacSHA256，更低版本回退 PBKDF2WithHmacSHA1。
 * 派生耗时较高，调用方需在后台线程执行，并在期间给出 loading 状态。</p>
 */
public final class AppPassword {
    /** 与参考项目一致：至少 4 个字符，仅限字母、数字和常用符号。 */
    public static final int MIN_LENGTH = 4;

    private static final int ITERATIONS = 120000;
    private static final int KEY_LENGTH_BITS = 256;
    private static final int SALT_BYTES = 16;

    /** 允许的符号，与参考项目保持同一字符集。 */
    private static final String PASSWORD_SYMBOLS = "!@#$%^&*()_+={}[];:,?";

    private AppPassword() { }

    /** 待写入的派生结果，用于指纹启用成功后再落盘。 */
    public static final class Stored {
        public final String hash;
        public final String salt;
        public final int iterations;

        Stored(String hash, String salt, int iterations) {
            this.hash = hash;
            this.salt = salt;
            this.iterations = iterations;
        }
    }

    public static boolean isAllowedChar(char c) {
        if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) {
            return true;
        }
        return PASSWORD_SYMBOLS.indexOf(c) >= 0;
    }

    /** 返回 0 表示合法，否则返回错误文案资源。 */
    public static int formatError(String password) {
        if (password == null || password.length() < MIN_LENGTH) {
            return R.string.app_password_too_short;
        }
        for (int i = 0; i < password.length(); i++) {
            if (!isAllowedChar(password.charAt(i))) {
                return R.string.app_password_invalid_chars;
            }
        }
        return 0;
    }

    /** 计算派生值，失败返回 null；此方法会阻塞，需在后台线程调用。 */
    public static Stored create(String password) {
        if (formatError(password) != 0) {
            return null;
        }
        byte[] salt = new byte[SALT_BYTES];
        new SecureRandom().nextBytes(salt);
        byte[] hash = derive(password, salt, ITERATIONS);
        if (hash == null) {
            return null;
        }
        return new Stored(Base64.encodeToString(hash, Base64.NO_WRAP),
                Base64.encodeToString(salt, Base64.NO_WRAP), ITERATIONS);
    }

    public static void persist(AppSettings settings, Stored stored, String hint) {
        settings.setAppPassword(stored.hash, stored.salt, stored.iterations, hint);
    }

    /** 校验密码；派生耗时较高，需在后台线程调用。 */
    public static boolean verify(AppSettings settings, String password) {
        if (password == null || !settings.hasAppPassword()) {
            return false;
        }
        String storedHash = settings.getAppPasswordHash();
        String storedSalt = settings.getAppPasswordSalt();
        if (storedHash == null || storedSalt == null) {
            return false;
        }
        try {
            byte[] salt = Base64.decode(storedSalt, Base64.NO_WRAP);
            byte[] expected = Base64.decode(storedHash, Base64.NO_WRAP);
            byte[] actual = derive(password, salt, settings.getAppPasswordIterations());
            return actual != null && MessageDigest.isEqual(expected, actual);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static byte[] derive(String password, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations,
                KEY_LENGTH_BITS);
        try {
            return factory().generateSecret(spec).getEncoded();
        } catch (NoSuchAlgorithmException | InvalidKeySpecException e) {
            return null;
        } finally {
            spec.clearPassword();
        }
    }

    private static SecretKeyFactory factory() throws NoSuchAlgorithmException {
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        } catch (NoSuchAlgorithmException e) {
            // Android 7.x 没有 SHA256 变体。
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1");
        }
    }
}
