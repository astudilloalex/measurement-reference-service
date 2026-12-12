package com.alexastudillo.measurementreference;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.ws.rs.Path;
import org.jboss.jandex.AnnotationTarget;
import org.jboss.jandex.Index;
import org.jboss.jandex.MethodInfo;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Static OpenAPI intentionally disables scanning. Independently index production classes, excluding test probes. */
final class ResourceInventory {
    private static final Set<String> METHODS = Set.of("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS");

    static void verify(JsonNode paths) throws IOException {
        Index index;
        try (var pathsInBuild = Files.walk(new File("build/classes/java/main").toPath())) {
            index = Index.of(pathsInBuild.filter(p -> p.toString().endsWith(".class"))
                .map(java.nio.file.Path::toFile).toArray(File[]::new));
        }
        verify(paths, index);
    }

    static void verify(JsonNode paths, Index index) {
        var declared = new TreeSet<String>();
        paths.properties().forEach(route -> route.getValue().properties().forEach(operation ->
            declared.add(operation.getKey().toUpperCase(Locale.ROOT) + " " + route.getKey())));
        assertEquals(declared, routes(index), "Production routes differ from the published contract");
    }

    static Set<String> routes(Index index) {
        var actual = new TreeSet<String>();
        for (var resource : index.getKnownClasses()) {
            if (!resource.hasDeclaredAnnotation(Path.class)) continue;
            for (var method : resource.methods()) {
                String fullPath = ("/" + path(resource) + "/" + path(method)).replaceAll("/+", "/");
                addMethods(method, fullPath.replaceFirst("/$", ""), actual);
            }
        }
        return actual;
    }

    private static String path(AnnotationTarget target) {
        var path = target.declaredAnnotation(Path.class);
        return path == null ? "" : path.value().asString();
    }

    private static void addMethods(MethodInfo method, String path, Set<String> actual) {
        for (var annotation : method.declaredAnnotations()) {
            var name = annotation.name();
            if (!name.toString().startsWith("jakarta.ws.rs.")) continue;
            if (METHODS.contains(name.local())) assertTrue(actual.add(name.local() + " " + path));
        }
    }
}
