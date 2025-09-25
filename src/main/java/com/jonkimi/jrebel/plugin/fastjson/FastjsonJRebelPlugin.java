package com.jonkimi.jrebel.plugin.fastjson;

import org.zeroturnaround.javarebel.*;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static com.jonkimi.jrebel.plugin.fastjson.Constants.FASTJSON1_CLASS_JSON;
import static com.jonkimi.jrebel.plugin.fastjson.Constants.FASTJSON2_CLASS_JSON;

public class FastjsonJRebelPlugin implements Plugin {
  private static final Logger log = LoggerFactory.getLogger("FastjsonPlugin");

  // A cache to store the detected Fastjson version for each ClassLoader.
  // This is crucial for performance and correctness in multi-classloader environments.
  private final Map<ClassLoader, FastjsonVersion> versionCache = new ConcurrentHashMap<>();

//  private static FastjsonVersion detectedVersion = FastjsonVersion.NOT_FOUND;

  @Override
  public void preinit() {
    com.alibaba.fastjson.JSON.toJSONString(new Object());
    FastjsonVersion detectedVersion = detectFastjsonVersion(getClass().getClassLoader());
    log.infoEcho("Fastjson JRebel Plugin preinit, current fastjson version: {}", detectedVersion);
//    Integration integration = IntegrationFactory.getInstance();

    Reloader reloader = ReloaderFactory.getInstance();
    reloader.addClassReloadListener(new FastjsonClassReloadListener(detectedVersion));

  }

  @Override
  public boolean checkDependencies(ClassLoader cl, ClassResourceSource crs) {
    // check if plugin should be enabled in classloader cl
    // 检查目标应用程序的 ClassLoader 中是否存在 Fastjson 的核心类
    // 如果存在，JRebel 才会加载这个插件，这是一种性能优化
//    if(crs.getClassResource("com.alibaba.fastjson.JSON") != null) {
//      log.infoEcho("find com.alibaba.fastjson.JSON");
//      return true;
//    }
//    else {
//      log.infoEcho("can not find com.alibaba.fastjson.JSON");
//      return false;
//    }
//    return crs.getClassResource("com.alibaba.fastjson.JSON") != null;

//    detectFastjsonVersion(crs);

    boolean fastjson1Exists = crs.getClassResource(FASTJSON1_CLASS_JSON) != null;
    boolean fastjson2Exists = crs.getClassResource(FASTJSON2_CLASS_JSON) != null;


    return fastjson1Exists || fastjson2Exists;
  }

  /**
   * Detects the Fastjson version for a given ClassLoader and caches the result.
   */
  private FastjsonVersion detectFastjsonVersion(ClassLoader classLoader) {
    // The computeIfAbsent method makes this thread-safe and efficient.
    return versionCache.computeIfAbsent(classLoader, cl -> {
      try {
        cl.loadClass(FASTJSON2_CLASS_JSON);
        log.info("Detected Fastjson 2.x in ClassLoader: " + cl);
        return FastjsonVersion.V2;
      } catch (ClassNotFoundException e) {
        // V2 not found, try V1
      }

      try {
        cl.loadClass(FASTJSON1_CLASS_JSON);
        log.info("Detected Fastjson 1.x in ClassLoader: " + cl);
        return FastjsonVersion.V1;
      } catch (ClassNotFoundException e) {
        // V1 also not found
      }

      log.warn("Could not detect any supported Fastjson version in ClassLoader: " + cl);
      return FastjsonVersion.NOT_FOUND;
    });
  }

//  private static void detectFastjsonVersion(ClassResourceSource crs) {
//    // 只要检测到任意一个版本的 Fastjson，就激活插件
//    boolean fastjson1Exists = crs.getClassResource(FASTJSON1_CLASS_JSON) != null;
//    boolean fastjson2Exists = crs.getClassResource(FASTJSON2_CLASS_JSON) != null;
//
//    if (fastjson2Exists) {
//      detectedVersion = FastjsonVersion.V2;
//      log.infoEcho("Fastjson 2.x detected. Plugin will use V2 cache clearing strategy.");
//    } else if (fastjson1Exists) {
//      detectedVersion = FastjsonVersion.V1;
//      log.infoEcho("Fastjson 1.x detected. Plugin will use V1 cache clearing strategy.");
//    } else {
//      detectedVersion = FastjsonVersion.NOT_FOUND;
//      log.infoEcho("No supported Fastjson version found. Plugin will not be enabled.");
//    }
//  }

  @Override
  public String getId() {
    return "fastjson-cache-clearer-plugin";
  }

  @Override
  public String getName() {
    return "Fastjson Cache Clearer Plugin";
  }

  @Override
  public String getDescription() {
    return "Clears Fastjson's internal caches (like JavaBeanInfo) after a class is reloaded by JRebel. " +
            "This prevents serialization/deserialization errors when a bean's structure is changed.";
  }

  @Override
  public String getAuthor() {
    return "Jonkimi";
  }

  @Override
  public String getWebsite() {
    return null;
  }
}
