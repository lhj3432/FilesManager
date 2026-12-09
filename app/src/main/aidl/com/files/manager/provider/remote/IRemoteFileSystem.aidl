package com.files.manager.provider.remote;

import com.files.manager.provider.remote.ParcelableException;

interface IRemoteFileSystem {
    void close(out ParcelableException exception);
}
