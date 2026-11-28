package rockchip.mp4.firmware.tools.boot;


import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.swing.JPanel;
import javax.swing.JWindow;
import javax.swing.SwingUtilities;

/**
 * 启动画面：无边框窗口铺 src/boot.png，自检状态以黑色小字直接叠在图片左下角。
 * <p>
 * 不额外占用窗口高度，也不加状态带/进度条，视觉上只保留一行文字
 * （例如「BMP0 / RKRS 图片解包 正在自检…  3 / 13」）。
 * <p>
 * 只在 GUI 启动路径使用；--headless / --list-modules / --version 等控制台分支、
 * 以及 --smoke 自动化冒烟都不经过这里。
 * 找不到 boot.png（jar 内与磁盘都没有）时 show() 返回 null，调用方照常启动。
 */
final class BootSplash {

    /** 默认停留时长：2.5 秒。 */
    static final int DEFAULT_MS = 2500;

    /** 主文字颜色：近黑，避免纯黑在高饱和背景上过硬。 */
    private static final Color TEXT_COLOR = new Color(18, 18, 20);
    /** 计数颜色：同色系、略淡，不抢主文字。 */
    private static final Color COUNT_COLOR = new Color(60, 60, 66);

    private final JWindow win;
    private final ImagePanel panel;

    private BootSplash(JWindow win, ImagePanel panel) {
        this.win = win;
        this.panel = panel;
    }

    /**
     * 立即显示启动画面（须在 EDT 调用）。
     *
     * @param baseDir 资源定位基准（通常是 dist 目录）
     * @return 句柄；缺图或无图形环境返回 null
     */
    static BootSplash show(File baseDir) {
        BufferedImage img = BootAssets.load("boot.png", baseDir);
        if (img == null) {
            System.err.println(Lang.t("splash.missing"));
            return null;
        }

        Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
        // 大图按屏幕 80% 等比收缩，避免小屏超出可视区
        BufferedImage shown = BootAssets.scale(img, (int) (screen.width * 0.8), (int) (screen.height * 0.8));

        JWindow win = new JWindow();
        ImagePanel panel = new ImagePanel(shown);
        win.setContentPane(panel);
        win.pack();
        win.setLocationRelativeTo(null);
        win.setAlwaysOnTop(true);
        win.setVisible(true);
        return new BootSplash(win, panel);
    }

    /**
     * 更新状态文字与进度（线程安全，可在任意线程调用）。
     *
     * @param text  状态文字，null 表示不变
     * @param done  已完成项
     * @param total 总项；0 表示不显示计数
     */
    void status(final String text, final int done, final int total) {
        Runnable r = () -> {
            if (win == null || !win.isDisplayable()) return;
            panel.status(text, done, total);
        };
        if (SwingUtilities.isEventDispatchThread()) r.run();
        else SwingUtilities.invokeLater(r);
    }

    /** 关闭启动画面（线程安全）。 */
    void close() {
        Runnable r = () -> {
            if (win != null) win.dispose();
        };
        if (SwingUtilities.isEventDispatchThread()) r.run();
        else SwingUtilities.invokeLater(r);
    }

    /** 按图片原尺寸（已缩放）贴图，并在图片左下角叠一行黑色状态字。 */
    private static final class ImagePanel extends JPanel {

        private final BufferedImage img;
        private String message = Lang.t("splash.starting");
        private int done;
        private int total;
        private final Font font;

        ImagePanel(BufferedImage img) {
            this.img = img;
            setPreferredSize(new Dimension(img.getWidth(), img.getHeight()));
            setBackground(Color.BLACK);
            setOpaque(true);
            // 字号随图片高度走：按整屏缩放过的小图也不会显得字大压图
            float size = Math.max(12f, Math.min(20f, img.getHeight() * 0.0165f));
            Font base = new Font("Microsoft YaHei UI", Font.PLAIN, Math.round(size));
            if (base.getFamily() == null || !base.getFamily().equals("Microsoft YaHei UI")) {
                base = new Font(Font.SANS_SERIF, Font.PLAIN, Math.round(size));
            }
            this.font = base;
        }

        void status(String text, int done, int total) {
            if (text != null) message = text;
            this.done = done;
            this.total = total;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

            int w = getWidth();
            int h = getHeight();
            int dw = img.getWidth();
            int dh = img.getHeight();
            // 等比居中；窗口尺寸等于图尺寸时即原样铺满
            double s = Math.min((double) w / dw, (double) h / dh);
            int tw = (int) Math.round(dw * s);
            int th = (int) Math.round(dh * s);
            int ix = (w - tw) / 2;
            int iy = (h - th) / 2;
            g2.drawImage(img, ix, iy, tw, th, null);

            paintStatus(g2, ix, iy, tw, th);
            g2.dispose();
        }

        /** 在图片区域内左下角画「状态文字 + 计数」，一行，不加任何底板。 */
        private void paintStatus(Graphics2D g2, int ix, int iy, int tw, int th) {
            String text = message;
            if (text == null || text.isEmpty()) return;

            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setFont(font);
            FontMetrics fm = g2.getFontMetrics();

            String count = total > 0 ? (done + " / " + total) : "";
            int padX = Math.max(16, Math.round(tw * 0.030f));
            int padY = Math.max(12, Math.round(th * 0.035f));
            int gap = Math.max(10, Math.round(fm.stringWidth("  ")) + 6);

            int left = ix + padX;
            int right = ix + tw - padX;
            int baseline = iy + th - padY - fm.getDescent();

            int countW = count.isEmpty() ? 0 : fm.stringWidth(count);
            int availW = right - left - (count.isEmpty() ? 0 : countW + gap);
            String shown = ellipsize(text, fm, Math.max(0, availW));

            g2.setColor(TEXT_COLOR);
            g2.drawString(shown, left, baseline);
            int cx = left + fm.stringWidth(shown) + (count.isEmpty() ? 0 : gap);
            if (!count.isEmpty() && cx + countW <= right) {
                g2.setColor(COUNT_COLOR);
                g2.drawString(count, cx, baseline);
            }
        }

        /** 超宽时截断并补省略号，保证不压到右下角。 */
        private static String ellipsize(String s, FontMetrics fm, int maxW) {
            if (maxW <= 0) return "";
            if (fm.stringWidth(s) <= maxW) return s;
            String dots = "…";
            int dotsW = fm.stringWidth(dots);
            int end = s.length();
            while (end > 0 && fm.stringWidth(s.substring(0, end)) + dotsW > maxW) {
                end--;
            }
            return end <= 0 ? "" : s.substring(0, end) + dots;
        }
    }
}
