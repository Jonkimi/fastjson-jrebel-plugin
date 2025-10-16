package com.jonkimi.jrebel.plugin.fastjson;

import org.zeroturnaround.javarebel.ClassEventListener;
import org.zeroturnaround.javarebel.Logger;
import org.zeroturnaround.javarebel.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.jonkimi.jrebel.plugin.fastjson.Constants.*;

public class FastjsonClassReloadListener implements ClassEventListener {
    private static final Logger log = LoggerFactory.getLogger("FastjsonPlugin");
    private final FastjsonVersion detectedVersion;

    private static final AtomicBoolean fastjson1AsmDisabled = new AtomicBoolean(false);

    public FastjsonClassReloadListener(FastjsonVersion detectedVersion) {
        this.detectedVersion = detectedVersion;
    }

    @Override
    public void onClassEvent(int eventType, Class<?> type) {
        if (eventType == ClassEventListener.EVENT_RELOADED) {
            log.info("Class reloaded: " + type.getName() + ". Attempting to clear Fastjson cache...");
            ClassLoader classLoader = type.getClassLoader();

            boolean success;
            switch (this.detectedVersion) {
                case V2:
                    success = clearFastjson2Cache(classLoader, type);
                    break;
                case V1:
                    success = clearFastjson1Cache(classLoader);
                    break;
                default:
                    log.warnEcho("No supported Fastjson version found, skipping cache clearing.");
                    return;
            }

            if (success) {
                log.info("Successfully cleared Fastjson's class cache for: " + type.getName());
            } else {
                log.warnEcho("Failed to clear some of Fastjson's caches for: " + type.getName());
            }
        }
    }

    @Override
    public int priority() {
        return 1;
    }

    private boolean clearFastjson1Cache(ClassLoader classLoader) {
        // Step 0: Dynamically disable ASM, only try this once.
        if (fastjson1AsmDisabled.compareAndSet(false, true)) {
            boolean asmDisabled = ReflectionHelper.setAsmEnable(classLoader, FASTJSON1_CLASS_SERIALIZE_CONFIG, false)
                                & ReflectionHelper.setAsmEnable(classLoader, FASTJSON1_CLASS_PARSER_CONFIG, false);
            if (!asmDisabled) {
                fastjson1AsmDisabled.set(false); // Allow retry if it failed
            }
        }

        boolean allCleared = true;

        // 1. Clear TypeUtils cache
        boolean typeUtilsCleared = ReflectionHelper.invokeStaticMethod(classLoader, FASTJSON1_CLASS_TYPE_UTILS, "clearClassMapping");
        if (!typeUtilsCleared) {
            log.info("'TypeUtils.clearClassMapping()' not found. Falling back to reflection on private fields.");
            allCleared &= ReflectionHelper.clearStaticMapField(classLoader, FASTJSON1_CLASS_TYPE_UTILS, "mappings");
        }

        // 2. Clear ParserConfig cache
        Optional<Object> parserConfigOpt = ReflectionHelper.getStaticSingleton(classLoader, FASTJSON1_CLASS_PARSER_CONFIG, "getGlobalInstance");
        if (parserConfigOpt.isPresent()) {
            Object parserConfig = parserConfigOpt.get();
            allCleared &= ReflectionHelper.invokeInstanceMethod(parserConfig, "clearDeserializers");
            allCleared &= ReflectionHelper.clearInstanceCollection(parserConfig, "mixInDeserializers", "clear");
            allCleared &= ReflectionHelper.clearInstanceMapField(parserConfig, "typeMapping");
        } else {
            allCleared = false;
        }

        // 3. Clear SerializeConfig cache
        Optional<Object> serializeConfigOpt = ReflectionHelper.getStaticSingleton(classLoader, FASTJSON1_CLASS_SERIALIZE_CONFIG, "getGlobalInstance");
        if (serializeConfigOpt.isPresent()) {
            Object serializeConfig = serializeConfigOpt.get();
            allCleared &= ReflectionHelper.invokeInstanceMethod(serializeConfig, "clearSerializers");
            allCleared &= ReflectionHelper.clearInstanceCollection(serializeConfig, "mixInSerializers", "clear");
        } else {
            allCleared = false;
        }

        return allCleared;
    }

    private boolean clearFastjson2Cache(ClassLoader classLoader, Class<?> reloadedClass) {
        // For Fastjson 2, the primary cleanup is done via provider-specific methods.
        // The ASM disabling is done via system property `fastjson2.creator=reflect` in the main plugin preinit.

        boolean allCleared = true;

        Optional<Object> readerProviderOpt = ReflectionHelper.invokeStaticMethodAndGetResult(classLoader, FASTJSON2_CLASS_JSON_FACTORY, "getDefaultObjectReaderProvider");
        if (readerProviderOpt.isPresent()) {
            allCleared &= ReflectionHelper.invokeInstanceMethod(readerProviderOpt.get(), "cleanup", new Class[]{Class.class}, reloadedClass);
        } else {
            allCleared = false;
            log.error("Failed to get ObjectReaderProvider for Fastjson 2.x.");
        }

        Optional<Object> writerProviderOpt = ReflectionHelper.invokeStaticMethodAndGetResult(classLoader, FASTJSON2_CLASS_JSON_FACTORY, "getDefaultObjectWriterProvider");
        if (writerProviderOpt.isPresent()) {
            allCleared &= ReflectionHelper.invokeInstanceMethod(writerProviderOpt.get(), "cleanup", new Class[]{Class.class}, reloadedClass);
        } else {
            allCleared = false;
            log.error("Failed to get ObjectWriterProvider for Fastjson 2.x.");
        }

        // Also clear caches from the Fastjson 1.x compatible layer, as they might be used.
        allCleared &= clearFastjson1CompatibleCaches(classLoader, reloadedClass);

        return allCleared;
    }

    private boolean clearFastjson1CompatibleCaches(ClassLoader classLoader, Class<?> reloadedClass) {
        boolean allCleared = true;

        // Cleanup for SerializeConfig (Fastjson 1.x compatible API)
        ReflectionHelper.getStaticSingleton(classLoader, FASTJSON1_COMPATIBLE_SERIALIZE_CONFIG, "getGlobalInstance")
            .flatMap(instance -> ReflectionHelper.invokeInstanceMethodAndGetResult(instance, "getProvider"))
            .ifPresent(provider -> {
                // Try to call clear(), fallback to clearing individual fields for older versions
                if (!ReflectionHelper.invokeInstanceMethod(provider, "clear")) {
                    //Fix fastjson 2.0.53 below
                    ReflectionHelper.clearInstanceCollection(provider, "cache", "clear");
                    ReflectionHelper.clearInstanceCollection(provider, "cacheFieldBased", "clear");
                    ReflectionHelper.clearInstanceCollection(provider, "mixInCache", "clear");
                }
            });

        // Cleanup for ParserConfig (Fastjson 1.x compatible API)
        ReflectionHelper.getStaticSingleton(classLoader, FASTJSON1_COMPATIBLE_PARSER_CONFIG, "getGlobalInstance")
            .flatMap(instance -> ReflectionHelper.invokeInstanceMethodAndGetResult(instance, "getProvider"))
            .ifPresent(provider -> {
                if (!ReflectionHelper.invokeInstanceMethod(provider, "clear")) {
                    //Fix fastjson 2.0.53 below
                    ReflectionHelper.clearInstanceCollection(provider, "cache", "clear");
                    ReflectionHelper.clearInstanceCollection(provider, "cacheFieldBased", "clear");
                    ReflectionHelper.clearInstanceCollection(provider, "mixInCache", "clear");
                }
            });

        // Clear TypeUtils cache
        allCleared &= ReflectionHelper.invokeStaticMethod(classLoader, FASTJSON1_CLASS_TYPE_UTILS, "clearClassMapping");

        // Clear BeanUtils cache
        allCleared &= ReflectionHelper.invokeStaticMethod(classLoader, FASTJSON1_CLASS_BEAN_UTILS, "cleanupCache", new Class[]{Class.class}, reloadedClass);

        return allCleared;
    }


    /**
     * A static helper class to encapsulate all reflection logic.
     */
    private static class ReflectionHelper {

        private static Optional<Class<?>> findClass(ClassLoader cl, String className) {
            try {
                return Optional.of(cl.loadClass(className));
            } catch (ClassNotFoundException e) {
                log.info("Class not found: " + className + ". This may be normal if the version doesn't contain it.");
                return Optional.empty();
            }
        }

        private static Optional<Object> getStaticSingleton(ClassLoader cl, String className, String methodName) {
            return findClass(cl, className)
                .flatMap(clazz -> {
                    try {
                        Method method = clazz.getMethod(methodName);
                        return Optional.ofNullable(method.invoke(null));
                    } catch (Exception e) {
                        log.error("Failed to get static singleton via " + className + "." + methodName + "()", e);
                        return Optional.empty();
                    }
                });
        }

        private static boolean invokeInstanceMethod(Object instance, String methodName) {
            return invokeInstanceMethod(instance, methodName, new Class[0]);
        }

        private static boolean invokeInstanceMethod(Object instance, String methodName, Class<?>[] argTypes, Object... args) {
            if (instance == null) {
                log.warn("Cannot invoke method '" + methodName + "' on a null instance.");
                return false;
            }
            try {
                Method method = instance.getClass().getMethod(methodName, argTypes);
                method.setAccessible(true);
                method.invoke(instance, args);
                log.info("Successfully invoked " + methodName + " on " + instance.getClass().getName());
                return true;
            } catch (NoSuchMethodException e) {
                log.info("Method '" + methodName + "' not found in " + instance.getClass().getName() + ", skipping.");
                return false;
            } catch (Exception e) {
                log.error("Failed to invoke " + methodName + " on " + instance.getClass().getName(), e);
                return false;
            }
        }
        
        private static Optional<Object> invokeInstanceMethodAndGetResult(Object instance, String methodName) {
            if (instance == null) {
                log.warn("Cannot invoke method '" + methodName + "' on a null instance.");
                return Optional.empty();
            }
            try {
                Method method = instance.getClass().getMethod(methodName);
                method.setAccessible(true);
                return Optional.ofNullable(method.invoke(instance));
            } catch (Exception e) {
                log.error("Failed to invoke and get result from " + methodName + " on " + instance.getClass().getName(), e);
                return Optional.empty();
            }
        }

        private static boolean invokeStaticMethod(ClassLoader cl, String className, String methodName) {
            return invokeStaticMethod(cl, className, methodName, new Class[0]);
        }
        
        private static boolean invokeStaticMethod(ClassLoader cl, String className, String methodName, Class<?>[] argTypes, Object... args) {
            return findClass(cl, className).map(clazz -> {
                try {
                    Method method = clazz.getMethod(methodName, argTypes);
                    method.setAccessible(true);
                    method.invoke(null, args);
                    log.info("Successfully invoked static method " + className + "." + methodName + "()");
                    return true;
                } catch (Exception e) {
                    log.error("Failed to invoke static method " + className + "." + methodName + "()", e);
                    return false;
                }
            }).orElse(false);
        }
        
        private static Optional<Object> invokeStaticMethodAndGetResult(ClassLoader cl, String className, String methodName) {
             return findClass(cl, className).flatMap(clazz -> {
                try {
                    Method method = clazz.getMethod(methodName);
                    method.setAccessible(true);
                    return Optional.ofNullable(method.invoke(null));
                } catch (Exception e) {
                    log.error("Failed to invoke static method and get result: " + className + "." + methodName + "()", e);
                    return Optional.empty();
                }
            });
        }

        private static boolean clearStaticMapField(ClassLoader cl, String className, String fieldName) {
            return findClass(cl, className).map(clazz -> {
                try {
                    Field field = clazz.getDeclaredField(fieldName);
                    field.setAccessible(true);
                    Map<?, ?> map = (Map<?, ?>) field.get(null);
                    if (map != null && !map.isEmpty()) {
                        map.clear();
                        log.info("Cleared static map field '" + fieldName + "' in " + className);
                    }
                    return true;
                } catch (Exception e) {
                    log.error("Failed to clear static map field '" + fieldName + "' in " + className, e);
                    return false;
                }
            }).orElse(false);
        }

        private static boolean clearInstanceMapField(Object instance, String fieldName) {
            if (instance == null) return false;
            try {
                Field field = findFieldInHierarchy(instance.getClass(), fieldName);
                if (field == null) {
                    log.info("Field '" + fieldName + "' not found in " + instance.getClass().getName() + " hierarchy, skipping.");
                    return false;
                }
                field.setAccessible(true);
                Map<?, ?> map = (Map<?, ?>) field.get(instance);
                if (map != null && !map.isEmpty()) {
                    map.clear();
                    log.info("Cleared instance map field '" + fieldName + "' in " + instance.getClass().getName());
                }
                return true;
            } catch (Exception e) {
                log.error("Failed to clear instance map field '" + fieldName + "' in " + instance.getClass().getName(), e);
                return false;
            }
        }

        private static boolean clearInstanceCollection(Object instance, String fieldName, String clearMethodName) {
            if (instance == null) return false;
            try {
                Field field = findFieldInHierarchy(instance.getClass(), fieldName);
                if (field == null) {
                    log.debug("Field '" + fieldName + "' not found in " + instance.getClass().getName() + " hierarchy, skipping.");
                    return true; // Not an error, just not present
                }
                field.setAccessible(true);
                Object fieldValue = field.get(instance);
                if (fieldValue != null) {
                    return invokeInstanceMethod(fieldValue, clearMethodName);
                }
                return true; // Field is null, nothing to clear
            } catch (Exception e) {
                log.error("Failed to clear instance collection field '" + fieldName + "' in " + instance.getClass().getName(), e);
                return false;
            }
        }

        private static Field findFieldInHierarchy(Class<?> clazz, String fieldName) {
            Class<?> current = clazz;
            while (current != null) {
                try {
                    return current.getDeclaredField(fieldName);
                } catch (NoSuchFieldException e) {
                    current = current.getSuperclass();
                }
            }
            return null;
        }

        private static boolean setAsmEnable(ClassLoader cl, String configClassName, boolean enabled) {
            return getStaticSingleton(cl, configClassName, "getGlobalInstance").map(instance -> {
                log.warnEcho("Attempting to " + (enabled ? "enable" : "disable") + " ASM for " + configClassName);
                boolean success = invokeInstanceMethod(instance, "setAsmEnable", new Class[]{boolean.class}, enabled);
                if (success) {
                    log.warnEcho("CRITICAL FIX: Dynamically " + (enabled ? "enabled" : "disabled") + " ASM for " + configClassName + " to ensure hot-reload stability.");
                }
                return success;
            }).orElse(false);
        }
    }
}
