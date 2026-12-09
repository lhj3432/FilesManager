package com.files.manager.provider.remote;

import com.files.manager.provider.remote.IRemoteFileSystem;
import com.files.manager.provider.remote.IRemoteFileSystemProvider;
import com.files.manager.provider.remote.IRemotePosixFileAttributeView;
import com.files.manager.provider.remote.IRemotePosixFileStore;
import com.files.manager.provider.remote.ParcelableObject;

interface IRemoteFileService {
    IRemoteFileSystemProvider getRemoteFileSystemProviderInterface(String scheme);

    IRemoteFileSystem getRemoteFileSystemInterface(in ParcelableObject fileSystem);

    IRemotePosixFileStore getRemotePosixFileStoreInterface(in ParcelableObject fileStore);

    IRemotePosixFileAttributeView getRemotePosixFileAttributeViewInterface(
        in ParcelableObject attributeView
    );
}
