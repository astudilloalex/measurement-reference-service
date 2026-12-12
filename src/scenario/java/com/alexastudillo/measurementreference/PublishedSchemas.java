package com.alexastudillo.measurementreference;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Dialects;
import com.networknt.schema.dialect.Dialect;
import com.networknt.schema.keyword.NonValidationKeyword;
import com.networknt.schema.SchemaRegistryConfig;
import java.util.HashMap;
import java.util.Map;

final class PublishedSchemas {
    private static final Dialect OPEN_API = Dialect.builder(Dialects.getOpenApi31())
        .keyword(new NonValidationKeyword("components")).build();
    private final SchemaRegistry registry = SchemaRegistry.withDefaultDialect(OPEN_API,
        b -> b.schemaRegistryConfig(SchemaRegistryConfig.builder().formatAssertionsEnabled(true).build()));
    private final Map<JsonNode, Schema> compiled = new HashMap<>();
    private final JsonNode components;

    PublishedSchemas(JsonNode document) {
        this.components = document.required("components");
    }

    Schema compile(JsonNode schema) {
        return compiled.computeIfAbsent(schema, source -> {
            // Keep local OpenAPI references resolvable from this schema's document root.
            ObjectNode root = source.deepCopy();
            root.set("components", components);
            return registry.getSchema(root);
        });
    }
}
