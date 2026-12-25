package com.lucas.localweave.smb;

/** SMB 目录中的一个条目。 */
public final class SmbEntry {
    public final String name;
    public final boolean directory;
    public final long size;

    SmbEntry(String name, boolean directory, long size) {
        this.name = name;
        this.directory = directory;
        this.size = size;
    }
}
