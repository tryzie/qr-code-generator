package com.eventdrop.utils;

import ke.co.skyworld.smp.query_manager.beans.FlexicoreArrayList;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;
import ke.co.skyworld.smp.query_manager.beans.TransactionWrapper;

/** Shorthand for building TransactionWrappers (flags are set explicitly, per Flexicore convention). */
public final class Results {
    private Results() {}

    public static <T> TransactionWrapper<T> ok(T data) {
        TransactionWrapper<T> w = new TransactionWrapper<>(data);
        w.setStatusCode(200);
        return w;
    }

    public static <T> TransactionWrapper<T> created(T data) {
        TransactionWrapper<T> w = new TransactionWrapper<>(data);
        w.setStatusCode(201);
        return w;
    }

    public static <T> TransactionWrapper<T> fail(int status, String message) {
        TransactionWrapper<T> w = new TransactionWrapper<>();
        w.setHasErrors(true);
        w.addError(message);
        w.setStatusCode(status);
        return w;
    }

    public static FlexicoreHashMap page(FlexicoreArrayList items, long total, int page, int size) {
        return new FlexicoreHashMap()
                .putValue("items", items)
                .putValue("total", total)
                .putValue("page", page)
                .putValue("size", size);
    }

    public static int pageSize(int requested) { return Math.max(1, Math.min(requested, 100)); }
}
