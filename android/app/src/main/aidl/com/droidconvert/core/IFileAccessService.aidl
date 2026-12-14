package com.droidconvert.core;

interface IFileAccessService {
    int getUid() = 1;
    boolean canRead(String path) = 2;
    boolean canWrite(String path) = 3;
    String[] listDirectory(String path) = 4;
    byte[] readFileChunk(String path, long offset, int maxBytes) = 5;
    long fileSize(String path) = 6;
    void destroy() = 16777114;
}
