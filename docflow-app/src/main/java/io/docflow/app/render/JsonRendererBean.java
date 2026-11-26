package io.docflow.app.render;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.core.render.JsonRenderer;
import org.springframework.stereotype.Component;

/**
 * Spring-managed wrapper that exposes JsonRenderer as a bean using
 * the application-wide ObjectMapper.
 */
@Component
public class JsonRendererBean extends JsonRenderer {

    public JsonRendererBean(ObjectMapper objectMapper) {
        super(objectMapper);
    }
}
