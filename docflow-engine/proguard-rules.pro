# Docflow engine — ProGuard rules.
# Conservative on purpose: Spring, Thymeleaf, Jackson and Renderer all use
# reflection, so renaming anything they touch breaks the app silently at
# runtime. We keep the entire public surface and only rename private
# members of the licence + seq packages (the two things an attacker would
# want to patch first).

-dontoptimize           # optimisation inlines @Scheduled/@Autowired-visible methods → breaks Spring
-dontshrink             # shrinking removes Thymeleaf-only getters; keep everything until targeted rules are proven safe
-dontnote               # noisy; re-enable while debugging a specific keep rule

# JDK 21 bytecode. ProGuard warns otherwise.
-target 21

# ── public API ──────────────────────────────────────────────────────
# The engine's public API is called from mapping jars loaded via ServiceLoader
# under a separate classloader; their calls use the reflected names. Keep
# every class + every member exactly as-is.
-keep public class io.docflow.api.** { *; }
-keep public @interface io.docflow.api.** { *; }
-keepclassmembers public class io.docflow.api.** { *; }

# ── enums ──────────────────────────────────────────────────────────
# Enum.valueOf(String) uses $VALUES + name() reflectively; ProGuard mangles
# them by default which breaks Jackson deserialisation and
# DocumentStore.Status.valueOf(…).
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
    private static final java.lang.Object[] $VALUES;
    <fields>;
}

# ── record components ──────────────────────────────────────────────
# Jackson, Thymeleaf and Renderer all reflect over record components; any
# renaming of accessor methods silently blanks UI fields.
-keepclassmembers class * extends java.lang.Record {
    <methods>;
}
-keepattributes RuntimeVisibleAnnotations,RuntimeInvisibleAnnotations
-keepattributes RuntimeVisibleParameterAnnotations,RuntimeInvisibleParameterAnnotations
-keepattributes AnnotationDefault,Signature,InnerClasses,EnclosingMethod
-keepattributes *Annotation*
-keepattributes MethodParameters          # Spring 6 needs -parameters

# ── Spring stereotypes ────────────────────────────────────────────
# Any class with a Spring annotation is instantiated reflectively; its
# constructors + public methods must keep their names.
-keep @org.springframework.stereotype.Component       class * { *; }
-keep @org.springframework.stereotype.Service         class * { *; }
-keep @org.springframework.stereotype.Controller      class * { *; }
-keep @org.springframework.stereotype.Repository      class * { *; }
-keep @org.springframework.web.bind.annotation.RestController class * { *; }
-keep @org.springframework.context.annotation.Configuration class * { *; }
-keep @org.springframework.boot.autoconfigure.SpringBootApplication class * { *; }

# @RequestMapping / @GetMapping / @PostMapping / @Autowired / @Value / @Scheduled
# are read from members, not just classes.
-keepclassmembers class io.docflow.** {
    @org.springframework.beans.factory.annotation.Autowired <init>(...);
    @org.springframework.beans.factory.annotation.Autowired <fields>;
    @org.springframework.beans.factory.annotation.Autowired <methods>;
    @org.springframework.beans.factory.annotation.Value <fields>;
    @org.springframework.beans.factory.annotation.Value <methods>;
    @org.springframework.scheduling.annotation.Scheduled <methods>;
    @jakarta.annotation.PostConstruct <methods>;
    @jakarta.annotation.PreDestroy <methods>;
}
-keepclassmembers @org.springframework.web.bind.annotation.RestController class * { *; }
-keepclassmembers @org.springframework.stereotype.Controller class * { *; }

# ── ServiceLoader & META-INF/services ─────────────────────────────
-keepnames class * implements io.docflow.api.Mapping
-keep class * implements io.docflow.api.Mapping { *; }

# ── Thymeleaf ─────────────────────────────────────────────────────
# Any getter/property accessed from a template must keep its name.
# Our templates reference model attributes + record components only;
# the public-class keep rule above already covers them. No extra rule
# needed here.

# ── Spring Boot launcher ──────────────────────────────────────────
-keep class org.springframework.boot.loader.** { *; }
-keep class io.docflow.engine.EngineApplication { public static void main(java.lang.String[]); }

# ── licence + seq internals ───────────────────────────────────────
# These are the actually-obfuscated bits. Keep public classes + public
# methods (controllers call them), rename everything else (private fields,
# private helpers, local variables).
-keep public class io.docflow.engine.licence.LicenceService { public *; }
-keep public class io.docflow.engine.licence.LicenceStatus { public *; }
-keep public class io.docflow.engine.licence.Licence { *; }
-keep public class io.docflow.engine.seq.H2SequenceStore { public *; }
-keepclassmembers class io.docflow.engine.licence.LicenceService$State { *; }
# Internal helpers get their private members mangled.

# ── silence warnings about missing optional deps in Spring Boot ───
-dontwarn org.springframework.**
-dontwarn org.apache.**
-dontwarn org.thymeleaf.**
-dontwarn com.fasterxml.**
-dontwarn org.h2.**
-dontwarn com.deepoove.**
-dontwarn javax.**
-dontwarn jakarta.**
-dontwarn org.eclipse.**
-dontwarn org.xmlpull.**
-dontwarn org.springframework.boot.**
-dontwarn com.sun.**

# Public main
-keepnames class * {
    public static void main(java.lang.String[]);
}
