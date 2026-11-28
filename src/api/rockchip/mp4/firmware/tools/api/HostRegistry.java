package rockchip.mp4.firmware.tools.api;

/**
 * 跨模块能力注册表。容器模块只认接口，不 import 任何兄弟模块的类：
 * <ul>
 *   <li>图片模块加载时 {@link #registerImageHost}，容器模块用 {@link #imageHost()} 取；
 *       没有图片模块时回落到 core 内置实现（反射加载，删掉 other/fuckbmp0.jar 仍能出图）。</li>
 *   <li>文案面板加载时 {@link #registerResourceSink}，容器模块用 {@link #resourceSink()} 投递资源表。</li>
 * </ul>
 * 注册动作由 boot 在模块加载时完成，模块 jar 之间零编译依赖。
 */
public final class HostRegistry {

    /** core 内置兜底图像宿主：不在 api 里直接引用，避免 api 反向依赖 core。 */
    private static final String CORE_HOST = "rockchip.mp4.firmware.tools.core.image.DefaultImageHost";

    private static volatile ImageHost imageHost;
    private static volatile ResourceSink resourceSink;
    private static volatile ImageHost coreHost;

    private HostRegistry() {
    }

    public static void registerImageHost(ImageHost host) {
        if (host != null && !"core".equals(host.id())) imageHost = host;
        else if (host != null) coreHost = host;
    }

    public static void registerResourceSink(ResourceSink sink) {
        if (sink != null) resourceSink = sink;
    }

    /** 优先图片模块，其次 core 兜底；都没有返回 null。 */
    public static ImageHost imageHost() {
        ImageHost h = imageHost;
        if (h != null) return h;
        ImageHost c = coreHost;
        if (c != null) return c;
        synchronized (HostRegistry.class) {
            if (coreHost == null) coreHost = loadCoreHost();
            return coreHost;
        }
    }

    public static ResourceSink resourceSink() {
        return resourceSink;
    }

    public static void clear() {
        imageHost = null;
        resourceSink = null;
        coreHost = null;
    }

    private static ImageHost loadCoreHost() {
        try {
            Class<?> k = Class.forName(CORE_HOST);
            return (ImageHost) k.newInstance();
        } catch (Throwable t) {
            return null;
        }
    }
}
