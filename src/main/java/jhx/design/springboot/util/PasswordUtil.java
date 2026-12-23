package jhx.design.springboot.util;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * 密码哈希工具：新密码统一走 BCrypt（强度 10，盐内嵌在哈希里）；
 * 老库里加盐 MD5 的账号仍然可以登录，登录成功后由 UserRealm 自动升级成 BCrypt。
 */
public final class PasswordUtil {

    private static final BCryptPasswordEncoder ENCODER = new BCryptPasswordEncoder(10);

    private PasswordUtil() {
    }

    /** 生成 BCrypt 哈希（每次结果都带随机盐，即使明文相同哈希也不同） */
    public static String hash(String rawPassword) {
        if (rawPassword == null) {
            return null;
        }
        return ENCODER.encode(rawPassword);
    }

    /** 是否已经是 BCrypt 格式（$2a$ / $2b$ / $2y$ 开头，共 60 位） */
    public static boolean isBcrypt(String stored) {
        return stored != null
                && (stored.startsWith("$2a$") || stored.startsWith("$2b$") || stored.startsWith("$2y$"))
                && stored.length() == 60;
    }

    /**
     * 校验明文密码。
     * BCrypt 账号直接用内嵌盐校验；老 MD5 账号回退到 MD5(明文 + salt)。
     */
    public static boolean matches(String rawPassword, String storedHash, String legacySalt) {
        if (rawPassword == null || storedHash == null) {
            return false;
        }
        if (isBcrypt(storedHash)) {
            try {
                return ENCODER.matches(rawPassword, storedHash);
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
        String legacyHash = MD5Util.md5WithSalt(rawPassword, legacySalt);
        if (legacyHash == null) {
            return false;
        }
        return java.security.MessageDigest.isEqual(
                legacyHash.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                storedHash.toLowerCase().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /** 旧格式（不是 BCrypt）才需要升级 */
    public static boolean needsUpgrade(String storedHash) {
        return storedHash != null && !isBcrypt(storedHash);
    }
}