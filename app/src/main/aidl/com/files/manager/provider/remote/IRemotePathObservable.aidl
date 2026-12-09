package com.files.manager.provider.remote;

import com.files.manager.provider.remote.ParcelableException;
import com.files.manager.util.RemoteCallback;

interface IRemotePathObservable {
    void addObserver(in RemoteCallback observer);

    void close(out ParcelableException exception);
}
