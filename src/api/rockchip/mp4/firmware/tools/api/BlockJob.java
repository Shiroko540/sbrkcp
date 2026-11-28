package rockchip.mp4.firmware.tools.api;

/**
 * 一块待出图的资源任务（由容器模块产出，交给图像模块解码）。
 * data 为已解密 / 已去壳的裸数据，容器模块不做像素解码。
 */
public final class BlockJob {

    public enum Kind {
        /** 帧序列（每帧 width*height*bpp/8 字节）。 */
        FRAME,
        /** 单张位图。 */
        BITMAP,
        /** 字库（定长头 + 字模位图）。 */
        FONT,
        /** 无法归类，仅原样落盘。 */
        RAW
    }

    /** 输出基名，不含扩展名。 */
    public String name = "block";
    public Kind kind = Kind.RAW;
    public int width;
    public int height;
    /** 帧数 / 字模数；RAW 时为 1。 */
    public int count = 1;
    /** 每像素位数：8 / 16 / 24 / 1（字模）。 */
    public int bpp = 16;
    /** 已解密的裸数据。 */
    public byte[] data = new byte[0];
    /** 调色板（bpp=8 时可用），每项 0xRRGGBB；null 表示按灰度解释。 */
    public int[] palette;
    /** 每行字节数；0 表示按 width*bpp/8 推导。 */
    public int stride;
    /** 附加说明（写进清单）。 */
    public String note = "";

    public BlockJob() {
    }

    public BlockJob(String name, Kind kind, int width, int height, int count, int bpp, byte[] data) {
        this.name = name;
        this.kind = kind;
        this.width = width;
        this.height = height;
        this.count = count;
        this.bpp = bpp;
        this.data = data;
    }

    public int rowBytes() {
        if (stride > 0) return stride;
        return (width * bpp + 7) / 8;
    }

    public int frameBytes() {
        return rowBytes() * height;
    }
}
