package com.micaftic.morpher.util;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class VarHandleHelper {
    private static final Logger LOGGER = LoggerFactory.getLogger(VarHandleHelper.class);
    public static Optional<VarHandle> findField(Class<?> cls, String str, Class<?> cls2) {
        try {
            return Optional.of(MethodHandles.privateLookupIn(cls, MethodHandles.lookup()).findVarHandle(cls, str, cls2));
        } catch (IllegalAccessException | NoSuchFieldException e) {
            LOGGER.warn("[SM] Failed to resolve VarHandle {}.{}", cls.getName(), str, e);
            return Optional.empty();
        }
    }
}