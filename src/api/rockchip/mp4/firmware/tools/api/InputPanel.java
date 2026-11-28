package rockchip.mp4.firmware.tools.api;

import java.io.File;

/**
 * 能被"外部投喂"输入的模块面板：拖放文件、命令行预选文件时由宿主调用。
 * 模块面板实现本接口后即可获得"拖入即用"能力。
 */
public interface InputPanel {

    /** 填入输入文件（不启动任务）。 */
    void setInputFile(File f);

    /** 外部投喂后立即开跑；返回 false 表示未启动（例如输出目录已存在、正在运行）。 */
    default boolean runNow() {
        return false;
    }

    /** 设置变更后重算"自动填充"的导出路径；用户手动改过的不动。默认什么都不做。 */
    default void refreshAutoOutput() {
    }
}
