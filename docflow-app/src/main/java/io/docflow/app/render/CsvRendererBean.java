package io.docflow.app.render;

import io.docflow.core.render.CsvRenderer;
import org.springframework.stereotype.Component;

/**
 * Spring-managed wrapper that exposes CsvRenderer as a bean.
 * CsvRenderer lives in docflow-core (no Spring dependency);
 * this thin subclass simply adds {@code @Component}.
 */
@Component
public class CsvRendererBean extends CsvRenderer {
}
