package jhx.design.springboot.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class MD5UtilTest {

    @ParameterizedTest(name = "md5({0}) = {1}")
    @CsvSource({
            "123456, e10adc3949ba59abbe56e057f20f883e",
            "abc, 900150983cd24fb0d6963f7d28e17f72",
            "CourseHub, 3dfa7f286df17fc5e8d2cf897c0e267d"
    })
    @DisplayName("已知向量：标准 MD5 结果")
    void md5_knownVectors(String input, String expected) {
        assertEquals(expected, MD5Util.md5(input));
    }

    @Test
    @DisplayName("空串：不是 null，结果为 32 位十六进制")
    void md5_emptyString() {
        String out = MD5Util.md5("");
        assertNotNull(out);
        assertEquals(32, out.length());
        assertTrue(out.matches("[0-9a-f]{32}"));
    }

    @Test
    @DisplayName("null 输入返回 null")
    void md5_null() {
        assertNull(MD5Util.md5(null));
    }

    @Test
    @DisplayName("加盐：等价于密码拼接盐后再取 MD5")
    void md5WithSalt_concatenation() {
        assertEquals(MD5Util.md5("123456abc"), MD5Util.md5WithSalt("123456", "abc"));
        assertNotEquals(MD5Util.md5("123456"), MD5Util.md5WithSalt("123456", "abc"));
    }

    @Test
    @DisplayName("盐为 null 时退化为不加盐")
    void md5WithSalt_nullSalt() {
        assertEquals(MD5Util.md5("123456"), MD5Util.md5WithSalt("123456", null));
    }

    @Test
    @DisplayName("密码为 null 返回 null")
    void md5WithSalt_nullPassword() {
        assertNull(MD5Util.md5WithSalt(null, "abc"));
    }

    @Test
    @DisplayName("盐生成：16 位十六进制，两次不相同")
    void generateSalt_formatAndUniqueness() {
        String a = MD5Util.generateSalt();
        String b = MD5Util.generateSalt();
        assertEquals(16, a.length());
        assertTrue(a.matches("[0-9a-f]{16}"));
        assertNotEquals(a, b);
    }
}
