package com.files.manager.provider.remote;

import com.files.manager.provider.common.ParcelableFileTime;
import com.files.manager.provider.common.ParcelablePosixFileMode;
import com.files.manager.provider.common.PosixGroup;
import com.files.manager.provider.common.PosixUser;
import com.files.manager.provider.remote.ParcelableException;
import com.files.manager.provider.remote.ParcelableObject;

interface IRemotePosixFileAttributeView {
    ParcelableObject readAttributes(out ParcelableException exception);

    void setTimes(
        in ParcelableFileTime lastModifiedTime,
        in ParcelableFileTime lastAccessTime,
        in ParcelableFileTime createTime,
        out ParcelableException exception
    );

    void setOwner(in PosixUser owner, out ParcelableException exception);

    void setGroup(in PosixGroup group, out ParcelableException exception);

    void setMode(in ParcelablePosixFileMode mode, out ParcelableException exception);

    void setSeLinuxContext(in ParcelableObject context, out ParcelableException exception);

    void restoreSeLinuxContext(out ParcelableException exception);
}
