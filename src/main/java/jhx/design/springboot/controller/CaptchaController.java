package jhx.design.springboot.controller;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Random;

@RestController
@RequestMapping("/captcha")
public class CaptchaController {

    private static final int WIDTH = 110;
    private static final int HEIGHT = 40;
    private static final int CODE_COUNT = 4;
    private static final String CHARS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

    /** 默认开启；UI 自动化测试实例可通过 CAPTCHA_ENABLED=false 关闭，生产不受影响。 */
    private static boolean enabled = true;

    @Value("${coursehub.captcha.enabled:true}")
    public void setEnabled(boolean value) {
        enabled = value;
    }

    @GetMapping
    public void generate(HttpServletResponse response, HttpSession session) throws IOException {

        Random random = new Random();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < CODE_COUNT; i++) {
            sb.append(CHARS.charAt(random.nextInt(CHARS.length())));
        }
        String captcha = sb.toString();

        session.setAttribute("captcha", captcha);

        BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();

        g.setColor(Color.WHITE);
        g.fillRect(0, 0, WIDTH, HEIGHT);

        for (int i = 0; i < 6; i++) {
            g.setColor(new Color(random.nextInt(180), random.nextInt(180), random.nextInt(180)));
            int x1 = random.nextInt(WIDTH), y1 = random.nextInt(HEIGHT);
            int x2 = random.nextInt(WIDTH), y2 = random.nextInt(HEIGHT);
            g.drawLine(x1, y1, x2, y2);
        }

        for (int i = 0; i < 30; i++) {
            g.setColor(new Color(random.nextInt(180), random.nextInt(180), random.nextInt(180)));
            int x = random.nextInt(WIDTH), y = random.nextInt(HEIGHT);
            g.fillRect(x, y, 2, 2);
        }

        g.setFont(new Font("Arial", Font.BOLD, 26));
        for (int i = 0; i < CODE_COUNT; i++) {
            g.setColor(new Color(random.nextInt(100), random.nextInt(100), random.nextInt(100)));
            int x = 15 + i * 22;
            int y = 28 + random.nextInt(6) - 3;
            g.drawString(String.valueOf(captcha.charAt(i)), x, y);
        }
        g.dispose();

        response.setContentType("image/png");
        response.setHeader("Cache-Control", "no-cache, no-store, must-revalidate");
        response.setHeader("Pragma", "no-cache");
        response.setDateHeader("Expires", 0);
        try (OutputStream os = response.getOutputStream()) {
            ImageIO.write(image, "png", os);
        }
    }

    public static boolean verify(String input, HttpSession session) {
        if (!enabled) return true;
        if (input == null) return false;
        Object stored = session.getAttribute("captcha");
        return stored != null && stored.toString().equalsIgnoreCase(input.trim());
    }

    public static void clear(HttpSession session) {
        session.removeAttribute("captcha");
    }
}
