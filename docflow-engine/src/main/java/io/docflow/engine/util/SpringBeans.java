package io.docflow.engine.util;

import org.springframework.beans.BeansException;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** Static access to the current Spring context. Used by non-Spring-managed
 *  classes (plain helpers) that occasionally need a bean. */
@Component
public class SpringBeans implements ApplicationContextAware {

    private static ApplicationContext ctx;

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        ctx = applicationContext;
    }

    public static <T> Optional<T> current(Class<T> type) {
        if (ctx == null) return Optional.empty();
        try { return Optional.ofNullable(ctx.getBean(type)); }
        catch (Exception e) { return Optional.empty(); }
    }
}
