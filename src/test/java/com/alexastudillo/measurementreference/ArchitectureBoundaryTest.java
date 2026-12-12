package com.alexastudillo.measurementreference;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.*;
import static org.junit.jupiter.api.Assertions.*;

class ArchitectureBoundaryTest {
    static final ArchRule PURE = classes().that().resideInAPackage("..domain..")
        .should().onlyDependOnClassesThat().resideInAnyPackage("java..", "..measurementreference.domain..");

    @Test void detectsIllegalDependency() {
        var fixture = new ClassFileImporter().importPackagesOf(getClass());
        assertTrue(PURE.evaluate(fixture).hasViolation(), "Missed HTTP dependency in domain");
    }

    @Test void boundaries() {
        var code = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackagesOf(getClass());
        PURE.check(code);
        disallow("application", "..measurementreference.api..", "..measurementreference.infrastructure..", "org.hibernate..", "jakarta.persistence..", "io.quarkus..", "com.alexastudillo.api.response..").check(code);
        disallow("api", "..measurementreference.infrastructure..").check(code);
        disallow("infrastructure", "..measurementreference.api..").check(code);
        classes().that().areAnnotatedWith("jakarta.persistence.Entity")
            .should().resideInAPackage("..measurementreference.infrastructure..").check(code);
    }

    ArchRule disallow(String layer, String... targets) {
        return noClasses().that().resideInAPackage("..measurementreference." + layer + "..")
            .should().dependOnClassesThat().resideInAnyPackage(targets);
    }
}
