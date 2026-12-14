package com.droidconvert.core;

interface IFileAccessService {
    int getUid();
    boolean canRead(String path);
    boolean canWrite(String path);
    String[] listDirectory(String path);
    void destroy() = 16777114;
}
