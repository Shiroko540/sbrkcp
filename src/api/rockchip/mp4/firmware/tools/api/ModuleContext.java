package rockchip.mp4.firmware.tools.api;

import java.io.File;

/** 宿主提供给面板的环境能力（不暴露 boot 内部实现）。 */
public interface ModuleContext {

    /** 默认输出目录（boot.jar 同级的 unpacked）。 */
    File defaultOutputDir();

    /** 最近一次打开固件所在目录。 */
    File lastInputDir();

    /** 输出一行日志到主界面日志区。 */
    void log(String line);

    /** 平台名，用于"关于/诊断"。 */
    String hostName();

    /** 上次使用过的输出目录；没有记录时返回 null。旧模块不实现也能运行。 */
    default File lastOutputDir() {
        return null;
    }

    /** 记住输入文件所在目录（下次浏览从这里开始）。 */
    default void rememberInputDir(File dir) {
    }

    /** 记住输出目录（下次自动填回）。 */
    default void rememberOutputDir(File dir) {
    }

    /**
     * 宿主按「设置」为该模块推导出的导出目录；返回 null 表示宿主不参与，面板回落到自己的旧逻辑。
     * 旧模块 jar 不实现也能加载运行。
     *
     * @param moduleId       模块 id（按模块记忆导出位置时使用）
     * @param moduleCategory 模块分类文本（决定落入 firmware / images / TXTFile 哪个分类）
     * @param input          当前输入文件；null 表示还没选文件，只要容器目录
     */
    default File preferredOutputDir(String moduleId, String moduleCategory, File input) {
        return null;
    }

    /** 记住某模块自己的导出目录（记忆设置关闭时宿主可忽略）。 */
    default void rememberModuleOutputDir(String moduleId, File dir) {
        rememberOutputDir(dir);
    }
}
