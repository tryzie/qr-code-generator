package com.eventdrop.storage;

import java.io.InputStream;

/** A (possibly ranged) download from a cloud provider. */
public record RemoteStream(int status, long contentLength, String contentRange, InputStream body) {}
