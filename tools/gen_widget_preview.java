import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;

/**
 * 生成负一屏三种尺寸的小组件预览图（0.6.0）。
 *
 * 为什么需要：此前三种尺寸（2×2 / 4×2 / 4×4）共用一张 600×432 的图，
 * 卡片比例分别是 143×143（1.0）、312×143（2.18）、312×297（1.05），
 * PA 按卡片区域缩放后预览必然拉伸变形。这里按各尺寸的真实比例分别绘制，
 * 使预览内容与最终卡片一致。
 *
 * 用法（仓库根目录）：
 *   java tools/gen_widget_preview.java <outDir>
 * 产物：
 *   widget_preview.png       4×2（桌面 provider 默认预览，保持原比例 250×180dp）
 *   widget_preview_2x2.png   143×143dp 比例
 *   widget_preview_4x2.png   312×143dp 比例
 *   widget_preview_4x4.png   312×297dp 比例
 */
public class gen_widget_preview {

    private static final float DENSITY = 2.4f;

    public static void main(String[] args) throws Exception {
        String dir = args.length > 0 ? args[0] : "app/res/drawable-nodpi";
        File d = new File(dir);
        if (!d.exists()) d.mkdirs();

        // 桌面默认预览：沿用原有 4x2 比例
        write(new File(d, "widget_preview.png"), 600, 432, Style.STANDARD, 2);
        // 负一屏三尺寸：按各自真实比例绘制
        write(new File(d, "widget_preview_2x2.png"), px(143), px(143), Style.COMPACT, 1);
        write(new File(d, "widget_preview_4x2.png"), px(312), px(143), Style.STANDARD, 2);
        write(new File(d, "widget_preview_4x4.png"), px(312), px(297), Style.TALL, 3);
    }

    private static int px(int dp) { return Math.round(dp * DENSITY); }

    private enum Style { COMPACT, STANDARD, TALL }

    private static void write(File f, int w, int h, Style style, int rows) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        // 磨砂玻璃底：半透明 + 顶部高光渐变 + 细亮描边
        int arc = Math.max(28, Math.round(w * 0.10f));
        g.setColor(new Color(0, 0, 0, 0));
        g.fillRect(0, 0, w, h);

        GradientPaint glass = new GradientPaint(0, 0, new Color(255, 255, 255, 235),
                0, h, new Color(232, 238, 246, 205));
        g.setPaint(glass);
        g.fillRoundRect(2, 2, w - 4, h - 4, arc, arc);
        g.setPaint(null);
        g.setColor(new Color(255, 255, 255, 170));
        g.setStroke(new BasicStroke(Math.max(1.5f, w * 0.004f)));
        g.drawRoundRect(2, 2, w - 5, h - 5, arc, arc);

        // 字号随卡片尺寸缩放，避免小卡字太大、大卡字太小
        float base = Math.min(w, h * 1.6f);
        Font title = new Font("SansSerif", Font.BOLD, Math.round(base * 0.075f));
        Font mono = new Font("Monospaced", Font.BOLD, Math.round(base * 0.105f));
        Font small = new Font("SansSerif", Font.PLAIN, Math.round(base * 0.052f));
        Font tiny = new Font("SansSerif", Font.PLAIN, Math.round(base * 0.045f));

        int pad = Math.round(w * 0.06f);
        int y = pad + Math.round(base * 0.075f);

        g.setFont(title);
        g.setColor(new Color(0x1A, 0x1A, 0x1A));
        g.drawString("待取", pad, y);
        g.setFont(small);
        g.setColor(new Color(0x6B, 0x72, 0x80));
        drawRight(g, rows + " 件 ›", w - pad, y);

        int lineY = y + Math.round(base * 0.045f);
        g.setColor(new Color(0x2A, 0x33, 0x42, 40));
        g.fillRect(pad, lineY, w - pad * 2, 2);

        String[][] samples = {
                {"2-2-2220", "丰巢智能柜"},
                {"3-3-3330", "菜鸟驿站"},
                {"5-1-1042", "兔喜生活"},
        };
        int rowH = Math.round((h - lineY - pad) / (float) Math.max(1, rows));
        for (int i = 0; i < rows; i++) {
            int cy = lineY + rowH * i + Math.round(rowH * 0.62f);
            g.setFont(mono);
            g.setColor(new Color(0x1A, 0x1A, 0x1A));
            g.drawString(samples[i % samples.length][0], pad, cy);

            g.setFont(small);
            g.setColor(new Color(0x6B, 0x72, 0x80));
            String place = samples[i % samples.length][1];
            if (style == Style.COMPACT) {
                // 2x2 空间窄，地点放第二行，不挤占取件码
                g.setFont(tiny);
                g.drawString(place, pad, cy + Math.round(base * 0.055f));
            } else {
                int cw = g.getFontMetrics().stringWidth(samples[i % samples.length][0]);
                g.drawString(place, pad + cw + Math.round(base * 0.05f), cy);
            }
            g.setFont(tiny);
            g.setColor(new Color(0x2F, 0x6F, 0xD0));
            drawRight(g, "取件", w - pad, cy);

            if (i < rows - 1) {
                g.setColor(new Color(0x2A, 0x33, 0x42, 26));
                g.fillRect(pad, lineY + rowH * (i + 1), w - pad * 2, 1);
            }
        }

        g.dispose();
        ImageIO.write(img, "png", f);
        System.out.println("written: " + f.getAbsolutePath() + " " + w + "x" + h
                + " (" + f.length() + " bytes)");
    }

    private static void drawRight(Graphics2D g, String s, int right, int baseline) {
        int w = g.getFontMetrics().stringWidth(s);
        g.drawString(s, right - w, baseline);
    }
}
