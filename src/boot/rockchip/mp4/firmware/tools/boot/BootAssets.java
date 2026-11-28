package rockchip.mp4.firmware.tools.boot;

import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

/**
 * 启动期图片资源（boot.png / icon.png）定位与读取。
 * <p>
 * 查找顺序：boot.jar 内根目录（build 时由 build.bat 从 src 拷入）→ 运行目录 →
 * 项目 src 目录 → 当前工作目录下的 src。这样开发期（dist\ 目录里跑）与
 * 打成 exe 之后（jar 内自带图）都能取到同一份图，不依赖外部路径。
 * <p>
 * 一律同步读成 BufferedImage：ImageIO.read 会等解码完成，
 * 避免用 ImageIcon 异步加载导致启动画面先白一帧。
 */
final class BootAssets {

    private BootAssets() {
    }

    /** 读不到返回 null，调用方自行降级（缺图不得阻塞启动）。 */
    static BufferedImage load(String name, File baseDir) {
        InputStream in = null;
        try {
            in = BootAssets.class.getResourceAsStream("/" + name);
            if (in == null) in = BootAssets.class.getResourceAsStream("/resources/" + name);
            if (in != null) {
                BufferedImage img = ImageIO.read(in);
                if (img != null) return img;
            }
        } catch (Throwable ignored) {
            // jar 内资源损坏时继续走文件系统兜底
        } finally {
            close(in);
        }

        for (File f : candidates(name, baseDir)) {
            if (f == null || !f.isFile()) continue;
            InputStream fis = null;
            try {
                fis = new FileInputStream(f);
                BufferedImage img = ImageIO.read(fis);
                if (img != null) return img;
            } catch (Throwable ignored) {
                // 换下一个候选路径
            } finally {
                close(fis);
            }
        }
        return null;
    }

    private static List<File> candidates(String name, File baseDir) {
        List<File> out = new ArrayList<>();
        if (baseDir != null) {
            out.add(new File(baseDir, name));
            File up = baseDir.getParentFile();
            if (up != null) {
                out.add(new File(new File(up, "src"), name));
                out.add(new File(up, name));
            }
        }
        File cwd = new File(System.getProperty("user.dir", "."));
        out.add(new File(new File(cwd, "src"), name));
        out.add(new File(cwd, name));
        return out;
    }

    /**
     * 高质量等比缩放。不用 Image#getScaledInstance：它是异步的，
     * 首次绘制往往先画出空白再刷新，启动画面会闪一下。
     */
    static BufferedImage scale(BufferedImage src, int maxW, int maxH) {
        if (src == null || maxW <= 0 || maxH <= 0) return src;
        int w = src.getWidth();
        int h = src.getHeight();
        if (w <= maxW && h <= maxH) return src;
        double k = Math.min(maxW / (double) w, maxH / (double) h);
        int nw = Math.max(1, (int) Math.round(w * k));
        int nh = Math.max(1, (int) Math.round(h * k));
        BufferedImage dst = new BufferedImage(nw, nh,
                src.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(src, 0, 0, nw, nh, null);
        } finally {
            g.dispose();
        }
        return dst;
    }

    /** 转成窗口图标用的 Image（保持原尺寸，交给系统缩放）。 */
    static Image iconImage(String name, File baseDir) {
        BufferedImage img = load(name, baseDir);
        return img;
    }

    private static void close(InputStream in) {
        if (in == null) return;
        try {
            in.close();
        } catch (Throwable ignored) {
            // 关闭失败无影响
        }
    }
}
