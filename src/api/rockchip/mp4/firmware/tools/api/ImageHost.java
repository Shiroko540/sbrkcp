package rockchip.mp4.firmware.tools.api;

import java.io.File;
import java.util.List;

/**
 * 图像宿主：把容器模块交来的 {@link BlockJob} 解码成 PNG。
 * 容器模块只做"切块 + 解密"，像素解码一律交给实现方（通常是图片模块）。
 */
public interface ImageHost {

    /** 实现方标识，写进日志与清单。 */
    String id();

    /**
     * 解码并写盘。
     *
     * @param jobs   任务列表，按顺序处理
     * @param outDir 输出目录（由实现方按 job.kind 分子目录）
     * @param pl     进度与取消；可为 null
     * @return 成功写出的 PNG 张数
     */
    int importBlocks(List<BlockJob> jobs, File outDir, ProgressListener pl) throws Exception;
}
