package com.hnp.backendofflinefirst.support;

import com.hnp.backendofflinefirst.service.AttachmentStorageService;
import com.hnp.backendofflinefirst.storage.BlobStore;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Stands in front of the attachment store for one test: notes each call made while a transaction was
 * open, and lets the test act in the gap between «the upload was allowed» and «its row is written».
 * Close it to put the real store back.
 */
public final class ObservedBlobStore implements AutoCloseable {

    /** Runs before the bytes of an upload are written. */
    public interface BeforePut {
        void run() throws Exception;
    }

    private final AttachmentStorageService service;
    private final Object original;
    private final List<String> insideTransaction = new CopyOnWriteArrayList<>();
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private volatile BeforePut beforePut = () -> { };

    public ObservedBlobStore(AttachmentStorageService proxied) {
        service = AopTestUtils.getUltimateTargetObject(proxied);
        original = ReflectionTestUtils.getField(service, "store");
        Object observed = Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{BlobStore.class}, (p, method, args) -> {
            calls.add(method.getName());
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                insideTransaction.add(method.getName());
            }
            if (method.getName().equals("put")) {
                beforePut.run();
            }
            try {
                return method.invoke(original, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
        ReflectionTestUtils.setField(service, "store", observed);
    }

    public void beforePut(BeforePut action) {
        beforePut = action;
    }

    public List<String> calls() {
        return calls;
    }

    /** The store calls a database connection was held for. */
    public List<String> insideTransaction() {
        return insideTransaction;
    }

    @Override
    public void close() {
        ReflectionTestUtils.setField(service, "store", original);
    }
}
