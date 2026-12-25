package com.lucas.localweave.lan;

/** 局域网扫描到的一台共享主机。 */
public final class DiscoveredHost {
    public final String name;
    public final String address;
    public final int port;
    public final boolean localWeave;
    /** 0 表示该设备装了 LocalWeave 但当前没有开启共享。 */
    public final boolean sharing;

    public DiscoveredHost(String name, String address, int port, boolean localWeave, boolean sharing) {
        this.name = name;
        this.address = address;
        this.port = port;
        this.localWeave = localWeave;
        this.sharing = sharing;
    }
}
