package rockchip.mp4.firmware.tools.api;

import java.util.List;

/**
 * 资源表投递口：容器模块把"这一坨里面有什么"推给文案/资源浏览面板的表格，避免用户二次打开文件。
 */
public interface ResourceSink {

    /** 实现方标识。 */
    String id();

    /**
     * 追加一张资源表。
     *
     * @param title   表标题（例：RK26 资源清单 · sample.rfw）
     * @param columns 列名
     * @param rows    行数据，长度与 columns 对齐；可全为 String
     */
    void attachResourceTable(String title, String[] columns, List<Object[]> rows);
}
