package io.docflow.core.render;

import java.util.List;
import java.util.Map;

public interface RecordRenderer {

    String format();
    String contentType();
    String fileExtension();
    byte[] render(List<Map<String, Object>> records) throws RenderException;

    class RenderException extends Exception {
        public RenderException(String message) { super(message); }
        public RenderException(String message, Throwable cause) { super(message, cause); }
    }
}
