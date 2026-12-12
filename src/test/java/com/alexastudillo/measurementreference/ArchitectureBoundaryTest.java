package com.alexastudillo.measurementreference;

import com.alexastudillo.measurementreference.application.InvalidUseCase;
import com.alexastudillo.measurementreference.domain.Allowed;
import com.alexastudillo.measurementreference.domain.Forbidden;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.*;
import static org.junit.jupiter.api.Assertions.*;

class ArchitectureBoundaryTest {
    private static final String ROOT = "com.alexastudillo.measurementreference.";
    private static final ArchRule PURE = classes().that().resideInAPackage(ROOT + "domain..")
        .should().onlyDependOnClassesThat().resideInAnyPackage("java..", ROOT + "domain..");

    @Test void detectsIllegalDependency() {
        requireHttpViolation(Forbidden.class);
    }

    @Test void allowedFixturePassesAndCannotSatisfyTheNegativeCheck() {
        PURE.check(new ClassFileImporter().importClasses(Allowed.class));
        assertThrows(AssertionError.class, () -> requireHttpViolation(Allowed.class));
    }

    private void requireHttpViolation(Class<?> type) {
        var fixture = new ClassFileImporter().importClasses(type);
        var result = PURE.evaluate(fixture);
        assertTrue(result.hasViolation(), "Missed HTTP dependency in domain");
        var details = result.getFailureReport().getDetails();
        assertEquals(1, details.size(), "Only the forbidden fixture may contribute a violation");
        assertTrue(details.getFirst().contains(Forbidden.class.getName() + ".response"));
        assertTrue(details.getFirst().contains("jakarta.ws.rs.core.Response"));
    }

    @Test void applicationCannotDependOnHttpJdbcOrEitherAdapter() {
        var fixture = new ClassFileImporter().importClasses(InvalidUseCase.class);
        var failures = applicationRule().evaluate(fixture).getFailureReport().getDetails();
        for (String field : new String[]{"api", "repository", "http", "connection"}) {
            assertTrue(failures.stream().anyMatch(line -> line.contains(InvalidUseCase.class.getName() + "." + field)),
                "Missed forbidden field " + field);
        }
    }

    @Test void boundaries() {
        var code = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackagesOf(getClass());
        PURE.check(code);
        applicationRule().check(code);
        disallow("api", ROOT + "infrastructure..").check(code);
        disallow("infrastructure", ROOT + "api..").check(code);
        classes().that().areAnnotatedWith("jakarta.persistence.Entity")
            .should().resideInAPackage(ROOT + "infrastructure..").check(code);
    }

    private ArchRule applicationRule() {
        return disallow("application", ROOT + "api..", ROOT + "infrastructure..",
            "jakarta..", "org.hibernate..", "io.quarkus..", "com.alexastudillo.api.response..",
            "java.sql..", "javax.sql..", "java.net.http..", "io.vertx..");
    }

    private ArchRule disallow(String layer, String... targets) {
        return noClasses().that().resideInAPackage(ROOT + layer + "..")
            .should().dependOnClassesThat().resideInAnyPackage(targets);
    }

    @Test void httpAdaptersMustUseApplicationOperationsInsteadOfTheStore() {
        var production = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackagesOf(getClass());
        noClasses().that().resideInAPackage(ROOT + "api..").should()
            .dependOnClassesThat().haveFullyQualifiedName(ROOT + "application.Store").check(production);
    }
}
