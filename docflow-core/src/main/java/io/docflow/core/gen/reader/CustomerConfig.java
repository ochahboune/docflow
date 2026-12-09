package io.docflow.core.gen.reader;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.util.List;
import java.util.Map;

public class CustomerConfig {
    private String version;
    private List<ReaderDef> readers = List.of();
    @JsonProperty("collection_readers")
    private List<CollectionReaderDef> collectionReaders = List.of();
    private Map<String, String> defaults = Map.of();

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
    public List<ReaderDef> getReaders() { return readers != null ? readers : List.of(); }
    public void setReaders(List<ReaderDef> readers) { this.readers = readers; }
    public List<CollectionReaderDef> getCollectionReaders() { return collectionReaders != null ? collectionReaders : List.of(); }
    public void setCollectionReaders(List<CollectionReaderDef> c) { this.collectionReaders = c; }
    public Map<String, String> getDefaults() { return defaults != null ? defaults : Map.of(); }
    public void setDefaults(Map<String, String> defaults) { this.defaults = defaults; }

    public static CustomerConfig parse(String yaml) {
        try {
            return new ObjectMapper(new YAMLFactory())
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .readValue(yaml, CustomerConfig.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("customer.yaml invalide : " + e.getMessage(), e);
        }
    }
}
