package rockchip.mp4.firmware.tools.modules.rfw.rk26;

/**
 * RK26 块解密：512 字节周期密钥 XOR。
 *
 * <p>密钥表在整个 RK26 系列（VER1 / VER2 / VER5，含不同方案与屏参）上完全一致，
 * 由实测多份固件的同位置字节反推得到，不是由文件名 / 样本名推导。
 * 明文块与密文块混存于同一固件：块内零率高的按明文处理，其余按 XOR 解密。</p>
 */
public final class Rk26Crypto {

    /** 密钥周期。 */
    public static final int PERIOD = 512;

    /** 明文判定的零率门限：块内 0x00 占比达到该值即视为未加密。 */
    public static final double PLAIN_ZERO_RATE = 0.02;

    private static final byte[] KEY = build();

    private Rk26Crypto() {
    }

    /** 块内零字节占比。 */
    public static double zeroRate(byte[] b) {
        if (b == null || b.length == 0) return 0.0;
        int z = 0;
        for (int i = 0; i < b.length; i++) if (b[i] == 0) z++;
        return (double) z / b.length;
    }

    /**
     * 是否按明文处理：零率达标即明文。
     * 帧序列等已知明文结构由调用方用结构判据（帧自相关）另行强制，不在此硬编码块号。
     */
    public static boolean isPlain(byte[] raw) {
        return zeroRate(raw) >= PLAIN_ZERO_RATE;
    }

    /** 512 周期 XOR 解密（对称，加密同一调用）。 */
    public static byte[] xor(byte[] raw) {
        if (raw == null) return new byte[0];
        byte[] out = new byte[raw.length];
        for (int i = 0; i < raw.length; i++) {
            out[i] = (byte) (raw[i] ^ KEY[i % PERIOD]);
        }
        return out;
    }

    private static byte[] build() {
        String hex = ""
                + "6e262cf3be9f9d51ea3034ce20511f98ff0cf2360550c8bb3fecddbd0685fab7"
                + "b3ab6aeac868e008ad9d6f9c3c98b08c4513541c1d1b1f15a7f1f00be34e0cc7"
                + "6096016ab5f0e2c150c6249e12f7588e40b9b7be8bfa25dd74d76f59467e1341"
                + "eefdf59139bc7495253c1ae1f1573005caf8729a1be69d26355d812b2b93bd01"
                + "3a540ca14b110698a191194a4e92301af2b2d5ae596c9e96fdf4ffa488e39f87"
                + "496c3a766d3d1aac1e770a5eff92526119ff7496ee13937ae0b9f01b5138b38d"
                + "2f59870265c1886b4c21aa7b16d550ce3780a41f46dfbdb0d9658fe115ce080f"
                + "7cee5a0c61503c90bf791abf0596b061ebed62534b3aeea4aa7795dfe9e744fb"
                + "2df8ba7eb21ee004eaead2d761f9909288e307b65a8f9b4e4f9ef9c838d9115d"
                + "4137f4dd5b7847958aacf5425daa0c5249c80d9da7322ed703b1419549502d89"
                + "275b0d0e726ffa0e0b70bc1542a226cbd526650ccbb1ec544545e539d57b77ff"
                + "9bc0c8384ee56e4abb429f43d1d05e04780f003e06bc073cc94d2a64b94377cf"
                + "93d7f8680038b97be8aaf38a4796278b4445c4c4ede0a126026fdd378792c601"
                + "0314a0e6aa2b6cdae59875353a2cbfccb527625fd0dc2a9bd7a24dd772657ad1"
                + "173a98e73c578eb6a03234c96ed1cacd8195bd6e0e845ca6cb0c425fc816e03e"
                + "acf3328e44560225dfcdaf1e1d3659b64458d1d5ea04c36b918d6f931c282745"
                ;
        byte[] k = new byte[PERIOD];
        for (int i = 0; i < PERIOD; i++) {
            k[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return k;
    }
}
