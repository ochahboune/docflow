package io.docflow.core.render;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.util.List;
import java.util.Map;

public class JsonRenderer implements RecordRenderer {

    private final ObjectMapper objectMapper;

    public JsonRenderer() {
        this.objectMapper = new ObjectMapper();
        this.objectMapper.enable(SerializationFeature.INDENT_OUTPUT);
    }

    public JsonRenderer(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String format() { return "json"; }

    @Override
    public String contentType() { return "application/json"; }

    @Override
    public String fileExtension() { return "json"; }

    @Override
    public byte[] render(List<Map<String, Object>> records) throws RenderException {
        try {
            return objectMapper.writeValueAsBytes(records);
        } catch (JsonProcessingException e) {
            throw new RenderException("Failed to render JSON", e);
        }
    }
}
