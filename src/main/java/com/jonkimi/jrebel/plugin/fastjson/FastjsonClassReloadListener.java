package com.jonkimi.jrebel.plugin.fastjson;

import org.zeroturnaround.javarebel.ClassEventListener;
import org.zeroturnaround.javarebel.Logger;
import org.zeroturnaround.javarebel.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.jonkimi.jrebel.plugin.fastjson.Constants.*;

public class FastjsonClassReloadListener implements ClassEventListener {
    private static final Logger log = LoggerFactory.getLogger("FastjsonPlugin");
    private final FastjsonVersion detectedVersion;

    // 用于跟踪 ASM 是否已被禁用的静态标志
    // 使用 AtomicBoolean 确保在多 ClassLoader 环境下的线程安全
    private static final AtomicBoolean fastjson1AsmDisabled =
            new AtomicBoolean(false);
    private static final AtomicBoolean fastjson2AsmDisabled =
            new AtomicBoolean(false);

    public FastjsonClassReloadListener(FastjsonVersion detectedVersion){
        this.detectedVersion = detectedVersion;
    }

    @Override
    public void onClassEvent(int eventType, Class<?> type) {

        if(eventType == ClassEventListener.EVENT_RELOADED){
            log.infoEcho("Class reloaded: " + type.getName() + ". Attempting to clear Fastjson cache...");
            ClassLoader classLoader = type.getClassLoader();

            switch (this.detectedVersion) {
                case V2:
                    clearFastjson2Cache(classLoader, type);
                    break;
                case V1:
                    clearFastjson1Cache(classLoader, type);
                    break;
                default:
                    // 在 checkDependencies 阶段已经过滤，理论上不会执行到这里
                    log.warnEcho("No supported Fastjson version found, skipping cache clearing.");
                    break;
            }

            log.infoEcho("Successfully cleared Fastjson's class cache for: " + type.getName());
        }

    }

    @Override
    public int priority() {
        return 1;
    }

    /**
     * Cache clearing logic for Fastjson 2.x
     */
    private void clearFastjson2Cache(ClassLoader classLoader, Class<?> reloadedClass) {
//        echoReloadedClassInfo(reloadedClass);
        if (fastjson2AsmDisabled.compareAndSet(false, true)) {
            try{

//                System.setProperty("fastjson2.creator", "reflect");// 默认使用反射创建对象 禁用 asm
                log.infoEcho("fastjson2.creator: " + System.getProperty("fastjson2.creator"));
                Class.forName(FASTJSON2_CLASS_JSON_FACTORY);
                // 1. 获取 JSONFactory 类
                Class<?> jsonFactoryClass = classLoader.loadClass(FASTJSON2_CLASS_JSON_FACTORY);

                Field creator = jsonFactoryClass.getDeclaredField("CREATOR");
                creator.setAccessible(true);
                log.infoEcho("JSONFactory fastjson2.creator:" + creator.get(null));
                // TODO change JSONFactory.defaultJSONPathCompiler to JSONPathCompilerReflect.INSTANCE
//                log.infoEcho("CRITICAL FIX: Dynamically disabled ASM for fastjson2");

            }catch (Exception e){
                log.error(e);
            }
        }

        try {
            // 1. 获取 JSONFactory 类
            Class<?> jsonFactoryClass = classLoader.loadClass(FASTJSON2_CLASS_JSON_FACTORY);

            // 2. 清理 ObjectReader 缓存
            try {
                // 2.1 获取 ObjectReaderProvider 实例: JSONFactory.getDefaultObjectReaderProvider()
                Method getReaderProviderMethod = jsonFactoryClass.getMethod("getDefaultObjectReaderProvider");
                Object readerProvider = getReaderProviderMethod.invoke(null); // Static method

                // 2.2 获取 cleanup(Class) 方法
                Class<?> objectReaderProviderClass = classLoader.loadClass(FASTJSON2_CLASS_OBJECT_READER_PROVIDER);
                Method cleanupReaderMethod = objectReaderProviderClass.getMethod("cleanup", reloadedClass);

                // 2.3 调用 readerProvider.cleanup(reloadedClass)
                cleanupReaderMethod.invoke(readerProvider, reloadedClass);
                log.infoEcho("Successfully cleaned up ObjectReader cache for class: " + reloadedClass.getName());

            } catch (Exception e) {
                log.error("Failed to cleanup Fastjson 2.x ObjectReader cache for class: " + reloadedClass.getName(), e);
            }

            // 3. 清理 ObjectWriter 缓存
            try {
                // 3.1 获取 ObjectWriterProvider 实例: JSONFactory.getDefaultObjectWriterProvider()
                Method getWriterProviderMethod = jsonFactoryClass.getMethod("getDefaultObjectWriterProvider");
                Object writerProvider = getWriterProviderMethod.invoke(null); // Static method

                // 3.2 获取 cleanup(Class) 方法
                Class<?> objectWriterProviderClass = classLoader.loadClass(FASTJSON2_CLASS_OBJECT_WRITER_PROVIDER);
                Method cleanupWriterMethod = objectWriterProviderClass.getMethod("cleanup", Class.class);

                // 3.3 调用 writerProvider.cleanup(reloadedClass)
                cleanupWriterMethod.invoke(writerProvider, reloadedClass);
                log.infoEcho("Successfully cleaned up ObjectWriter cache for class: " + reloadedClass.getName());

            } catch (Exception e) {
                log.error("Failed to cleanup Fastjson 2.x ObjectWriter cache for class: " + reloadedClass.getName(), e);
            }

            // 4. Broader cleanup for global configs (insurance)
            // Cleanup for SerializeConfig (Fastjson 1.x compatible API)
            try {
                Class<?> serializeConfigClass = classLoader.loadClass(FASTJSON1_COMPATIBLE_SERIALIZE_CONFIG);

                Method getGlobalInstance = serializeConfigClass.getMethod("getGlobalInstance");
                Object serializeConfigInstance = getGlobalInstance.invoke(null);

                Method getProviderFromSerializeConfig = serializeConfigClass.getMethod("getProvider");
                Object providerFromSerializeConfig = getProviderFromSerializeConfig.invoke(serializeConfigInstance);

                if (providerFromSerializeConfig != null) {
                    try {
                        Method clearMethod = providerFromSerializeConfig.getClass().getMethod("clear");
                        clearMethod.invoke(providerFromSerializeConfig);
                    } catch (NoSuchMethodException e)
                    {
                        //fix 2.0.53 below
                        clearCustomInstanceCollection(providerFromSerializeConfig,"cache", "clear");
                        clearCustomInstanceCollection(providerFromSerializeConfig,"cacheFieldBased", "clear");
                        clearCustomInstanceCollection(providerFromSerializeConfig,"mixInCache", "clear");

                    }

                    log.infoEcho("Cleared cache for provider from SerializeConfig.getGlobalInstance()");
                } else {
                    log.error("Failed to clear cache for provider from SerializeConfig.getGlobalInstance()");
                }
            } catch (ClassNotFoundException e) {
                log.error("Fastjson 1.x compatible SerializeConfig not found, skipping its cleanup. This is normal for pure Fastjson 2.x setups.");
            }

            // Cleanup for ParserConfig (Fastjson 1.x compatible API)
            try {
                Class<?> parserConfigClass = classLoader.loadClass(FASTJSON1_COMPATIBLE_PARSER_CONFIG);

                Method getGlobalInstance = parserConfigClass.getMethod("getGlobalInstance");
                Object parserConfigInstance = getGlobalInstance.invoke(null);

                Method getProviderFromParserConfig = parserConfigClass.getMethod("getProvider");
                Object providerFromParserConfig = getProviderFromParserConfig.invoke(parserConfigInstance);

                if (providerFromParserConfig != null) {

                    try {
                        Method clearMethod = providerFromParserConfig.getClass().getMethod("clear");
                        clearMethod.invoke(providerFromParserConfig);
                    } catch (NoSuchMethodException e){
                        //fix 2.0.53 below
                        clearCustomInstanceCollection(providerFromParserConfig,"cache", "clear");
                        clearCustomInstanceCollection(providerFromParserConfig,"cacheFieldBased", "clear");
                        clearCustomInstanceCollection(providerFromParserConfig,"mixInCache", "clear");
                    }
                    log.infoEcho("Cleared cache for provider from ParserConfig.getGlobalInstance()");
                } else {
                    log.error("Failed to clear cache for provider from ParserConfig.getGlobalInstance()");
                }
            } catch (ClassNotFoundException e) {
                log.error("Fastjson 1.x compatible ParserConfig not found, skipping its cleanup. This is normal for pure Fastjson 2.x setups.");
            }

            // Clear TypeUtils cache (JavaBeaninfoEcho, class mappings, etc.)
            try {
                Class<?> typeUtilsClass = classLoader.loadClass(FASTJSON1_CLASS_TYPE_UTILS);
                try {
                    // First, try the public API, which is cleaner and safer
                    Method clearCacheMethod = typeUtilsClass.getMethod("clearClassMapping");
                    clearCacheMethod.invoke(null);
                    log.infoEcho("Successfully cleared Fastjson 1.x TypeUtils cache via 'clearClassMapping()'.");
                } catch (NoSuchMethodException e) {
                    // Fallback for very old versions: reflect on private fields
                    log.infoEcho("'TypeUtils.clearClassMapping()' not found. Falling back to reflection on private fields.");
                    clearStaticPrivateFieldMap(typeUtilsClass, "mappings");
//                clearStaticPrivateFieldMap(typeUtilsClass, "classCache");
                }
            } catch (Exception e) {
                log.error("Failed to clear Fastjson 1.x TypeUtils cache.", e);
            }

            // Clear BeanUtils cache (JavaBeaninfoEcho, class mappings, etc.)
            try {
                Class<?> typeUtilsClass = classLoader.loadClass(FASTJSON1_CLASS_BEAN_UTILS);
                try {
                    // First, try the public API, which is cleaner and safer
                    Method clearCacheMethod = typeUtilsClass.getMethod("cleanupCache", Class.class);
                    clearCacheMethod.invoke(null, reloadedClass);
                    log.infoEcho("Successfully cleared Fastjson 2.x BeanUtils cache via 'cleanupCache()'.");
                } catch (NoSuchMethodException e) {
                    // Fallback for very old versions: reflect on private fields
                    log.infoEcho("'BeanUtils.cleanupCache()' not found. Falling back to reflection on private fields.");
                    clearStaticPrivateFieldMap(typeUtilsClass, "mappings");
//                clearStaticPrivateFieldMap(typeUtilsClass, "classCache");
                }
            } catch (Exception e) {
                log.error("Failed to clear Fastjson 2.x BeanUtils cache.", e);
            }


            log.infoEcho("Completed comprehensive cache clearing for Fastjson 2.x.");

        } catch (ClassNotFoundException e) {
            log.error("Could not find essential Fastjson 2.x classes. Cache clearing aborted.", e);
        } catch (Exception e) {
            log.error("An unexpected error occurred during precise cache cleanup for Fastjson 2.x.", e);
        }
    }

    /**
     * Cache clearing logic for Fastjson 1.x
     *
     */
    private void clearFastjson1Cache(ClassLoader classLoader, Class<?> type) {
//        echoReloadedClassInfo(type);

        // 新增步骤 0: 动态禁用 ASM 功能
        if (fastjson1AsmDisabled.compareAndSet(false, true)) {
            try {
                Class<?> serializeConfigClass = classLoader.loadClass(FASTJSON1_CLASS_SERIALIZE_CONFIG);
                Method getInstanceMethod = serializeConfigClass.getMethod("getGlobalInstance");
                Object serializeConfigInstance = getInstanceMethod.invoke(null);

                Method setAsmEnableMethod = serializeConfigClass.getMethod("setAsmEnable", boolean.class);
                setAsmEnableMethod.invoke(serializeConfigInstance, false); // <-- 关键调用

                log.warnEcho("CRITICAL FIX: Dynamically disabled ASM for SerializeConfig.getGlobalInstance() to ensure hot-reload stability.");

            } catch (Exception e) {
                // 如果失败了，允许下次重试
                fastjson1AsmDisabled.set(false);
                log.error("Failed to dynamically disable ASM for Fastjson. Hot-reload might still be unstable.", e);
            }

            try {
                Class<?> serializeConfigClass = classLoader.loadClass(FASTJSON1_CLASS_PARSER_CONFIG);
                Method getInstanceMethod = serializeConfigClass.getMethod("getGlobalInstance");
                Object serializeConfigInstance = getInstanceMethod.invoke(null);

                Method setAsmEnableMethod = serializeConfigClass.getMethod("setAsmEnable", boolean.class);
                setAsmEnableMethod.invoke(serializeConfigInstance, false); // <-- 关键调用

                log.warnEcho("CRITICAL FIX: Dynamically disabled ASM for ParserConfig.getGlobalInstance() to ensure hot-reload stability.");

            } catch (Exception e) {
                // 如果失败了，允许下次重试
                fastjson1AsmDisabled.set(false);
                log.error("Failed to dynamically disable ASM for Fastjson. Hot-reload might still be unstable.", e);
            }
        }

//        ClassLoader correctClassLoader = classLoader;
//        ClassLoader originalTCCL = Thread.currentThread().getContextClassLoader();
//
//        log.warnEcho("JRebel event ClassLoader: " + correctClassLoader);
//        log.warnEcho("Original Thread Context ClassLoader: " + originalTCCL);
//        if (correctClassLoader != originalTCCL) {
//            log.warnEcho("Context ClassLoader mismatch detected! Temporarily setting TCCL to the JRebel ClassLoader to guide Fastjson's ASM.");
//            Thread.currentThread().setContextClassLoader(correctClassLoader);
//        }

        boolean allCleared = true;

        // 1. Clear TypeUtils cache (JavaBeaninfoEcho, class mappings, etc.)
        try {
            Class<?> typeUtilsClass = classLoader.loadClass(FASTJSON1_CLASS_TYPE_UTILS);
            try {
                // First, try the public API, which is cleaner and safer
                Method clearCacheMethod = typeUtilsClass.getMethod("clearClassMapping");
                clearCacheMethod.invoke(null);
                log.infoEcho("Successfully cleared Fastjson 1.x TypeUtils cache via 'clearClassMapping()'.");
            } catch (NoSuchMethodException e) {
                // Fallback for very old versions: reflect on private fields
                log.infoEcho("'TypeUtils.clearClassMapping()' not found. Falling back to reflection on private fields.");
                clearStaticPrivateFieldMap(typeUtilsClass, "mappings");
//                clearStaticPrivateFieldMap(typeUtilsClass, "classCache");
            }
        } catch (Exception e) {
            log.error("Failed to clear Fastjson 1.x TypeUtils cache.", e);
            allCleared = false;
        }

        // 2. Clear ParserConfig cache (deserializers)
        try {
            Class<?> parserConfigClass = classLoader.loadClass(FASTJSON1_CLASS_PARSER_CONFIG);
            Method getInstanceMethod = parserConfigClass.getMethod("getGlobalInstance");
            Object parserConfigInstance = getInstanceMethod.invoke(null);

            Method clearDeserializersMethod = parserConfigClass.getMethod("clearDeserializers");
            clearDeserializersMethod.invoke(parserConfigInstance);
            log.infoEcho("Successfully cleared Fastjson 1.x ParserConfig (deserializer) cache.");

            clearCustomInstanceCollection(parserConfigInstance, "mixInDeserializers", "clear");
            log.infoEcho("Successfully cleared Fastjson 1.x ParserConfig (mixInDeserializers) cache.");
            clearInstanceFieldMap(parserConfigInstance, "typeMapping");
            log.infoEcho("Successfully cleared Fastjson 1.x ParserConfig (typeMapping) cache.");
        } catch (Exception e) {
            log.error("Failed to clear Fastjson 1.x ParserConfig cache.", e);
            allCleared = false;
        }

        // 3. Clear SerializeConfig cache (serializers)
        try {
            Class<?> serializeConfigClass = classLoader.loadClass(FASTJSON1_CLASS_SERIALIZE_CONFIG);
            Method getInstanceMethod = serializeConfigClass.getMethod("getGlobalInstance");
            Object serializeConfigInstance = getInstanceMethod.invoke(null);

            Method clearSerializersMethod = serializeConfigClass.getMethod("clearSerializers");
            clearSerializersMethod.invoke(serializeConfigInstance);
            log.infoEcho("Successfully cleared Fastjson 1.x SerializeConfig (serializer) cache.");

            clearCustomInstanceCollection(serializeConfigInstance, "mixInSerializers", "clear");
            log.infoEcho("Successfully cleared Fastjson 1.x SerializeConfig (mixInSerializers) cache.");
        } catch (Exception e) {
            log.error("Failed to clear Fastjson 1.x SerializeConfig cache.", e);
            allCleared = false;
        }

        if (allCleared) {
            log.infoEcho("Completed comprehensive cache clearing for Fastjson 1.x.");
        } else {
            log.warnEcho("Completed cache clearing for Fastjson 1.x with some errors.");
        }

    }

    private static void echoReloadedClassInfo(Class<?> type) {
        log.infoEcho("JRebel reloaded class: " + type.getName());
        log.infoEcho("Class identity hash code: " + System.identityHashCode(type));
        log.infoEcho("Loaded by ClassLoader: " + type.getClassLoader());
        // 打印所有方法，确认新/旧方法是否存在
        log.infoEcho(">>>> Methods in reloaded class definition:");
        for (Method method : type.getDeclaredMethods()) {
            log.infoEcho("  - " + method.getName());
        }
        log.infoEcho("<<<< End of methods list.");
    }

    /**
     * Helper method to clear a private static Map field via reflection.
     */
    private void clearStaticPrivateFieldMap(Class<?> targetClass, String fieldName) {
        try {
            Field field = targetClass.getDeclaredField(fieldName);
            field.setAccessible(true);
            Map<?, ?> map = (Map<?, ?>) field.get(null);
            if (map != null && !map.isEmpty()) {
                map.clear();
                log.infoEcho("Cleared private field '" + fieldName + "' in " + targetClass.getSimpleName());
            } else {
                log.infoEcho("Private field '" + fieldName + "' in " + targetClass.getSimpleName() + " was already empty. No action taken.");
            }
        } catch (NoSuchFieldException e) {
            // This is fine, the version of Fastjson might not have this field.
            log.infoEcho("Field '" + fieldName + "' not found in " + targetClass.getName() + ", skipping.");
        } catch (Exception e) {
            log.infoEcho("Failed to clear private field '" + fieldName + "' in " + targetClass.getName(), e);
        }
    }

    private void clearInstanceFieldMap(Object instance, String fieldName) {
        if (instance == null) {
            log.infoEcho("Instance is null, cannot clear field '" + fieldName + "'.");
            return;
        }
        Class<?> targetClass = instance.getClass();
        try {

            Field field = targetClass.getDeclaredField(fieldName);
            field.setAccessible(true);
            Map<?, ?> map = (Map<?, ?>) field.get(instance);
            if (map != null && !map.isEmpty()) {
                map.clear();
                log.infoEcho("Cleared private field '" + fieldName + "' in " + targetClass.getSimpleName());
            } else {
                log.infoEcho("Private field '" + fieldName + "' in " + targetClass.getSimpleName() + " was already empty. No action taken.");
            }
        } catch (NoSuchFieldException e) {
            // This is fine, the version of Fastjson might not have this field.
            log.infoEcho("Field '" + fieldName + "' not found in " + targetClass.getName() + ", skipping.");
        } catch (Exception e) {
            log.infoEcho("Failed to clear private field '" + fieldName + "' in " + targetClass.getName(), e);
        }
    }

    /**
     * A generic helper method to clear a private field on a given OBJECT INSTANCE.
     * It works for any field type that has a specific "clear" method (e.g., custom Maps).
     *
     * @param instance The object instance whose field needs to be cleared.
     * @param fieldName The name of the custom Map field within the instance.
     * @param clearMethodName The name of the method to call on the field's object to clear it (e.g., "clear").
     */
    private void clearCustomInstanceCollection(Object instance, String fieldName, String clearMethodName) {
        if (instance == null) {
            log.warn("Instance is null, cannot clear field '" + fieldName + "'.");
            return;
        }
        try {
            Field field = findField(instance.getClass(), fieldName);
            if (field == null) {
                log.debug("Field '" + fieldName + "' not found in class " + instance.getClass().getName() + " or its superclasses. Skipping.");
                return;
            }

            field.setAccessible(true);
            Object fieldValue = field.get(instance);

            if (fieldValue != null) {
                try {
                    // Find the clear method on the fieldValue's class
                    Method clearMethod = fieldValue.getClass().getMethod(clearMethodName);
                    clearMethod.invoke(fieldValue);
                    log.info("Successfully cleared custom instance collection '" + fieldName + "' in "
                            + instance.getClass().getName() + " by calling '" + clearMethodName + "()'.");
                } catch (NoSuchMethodException e) {
                    log.error("The custom collection in field '" + fieldName + "' of class "
                            + instance.getClass().getName() + " does not have a '" + clearMethodName + "()' method.", e);
                }
            }
        } catch (Exception e) {
            log.error("Failed to clear custom instance collection '" + fieldName + "' in object of class " + instance.getClass().getName(), e);
        }
    }
    /**
     * Helper method to find a field in a class or its superclasses.
     */
    private Field findField(Class<?> clazz, String fieldName) {
        Class<?> current = clazz;
        while (current != null) {
            try {
                return current.getDeclaredField(fieldName);
            } catch (NoSuchFieldException e) {
                // Field not in current class, try superclass
                current = current.getSuperclass();
            }
        }
        return null;
    }
}
