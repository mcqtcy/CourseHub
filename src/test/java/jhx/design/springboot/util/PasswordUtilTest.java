package jhx.design.springboot.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PasswordUtilTest {

    @Test
    @DisplayName("BCrypt 每次加密结果不同但都能校验通过")
    void bcryptRoundTrip() {
        String a = PasswordUtil.hash("123456");
        String b = PasswordUtil.hash("123456");
        assertTrue(PasswordUtil.isBcrypt(a));
        assertTrue(PasswordUtil.isBcrypt(b));
        assertNotEquals(a, b);
        assertTrue(PasswordUtil.matches("123456", a, ""));
        assertTrue(PasswordUtil.matches("123456", b, ""));
        assertFalse(PasswordUtil.matches("1234567", a, ""));
    }

    @Test
    @DisplayName("旧 MD5+salt 密文仍可校验，并标记需要升级")
    void legacyMd5StillWorks() {
        String salt = "abc123456789";
        String old = MD5Util.md5WithSalt("123456", salt);
        assertFalse(PasswordUtil.isBcrypt(old));
        assertTrue(PasswordUtil.matches("123456", old, salt));
        assertFalse(PasswordUtil.matches("654321", old, salt));
        assertTrue(PasswordUtil.needsUpgrade(old));
    }

    @Test
    @DisplayName("畸形密文不会误判为 BCrypt 或通过校验")
    void malformedStoredValueRejected() {
        assertFalse(PasswordUtil.isBcrypt(null));
        assertFalse(PasswordUtil.isBcrypt("$2a$10$short"));
        assertFalse(PasswordUtil.isBcrypt("$3a$10$01234567890123456789012345678901234567890123456789012"));
        assertFalse(PasswordUtil.matches("123456", "", ""));
        assertTrue(PasswordUtil.needsUpgrade("$2a$10$short"));
    }
}