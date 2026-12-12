package com.alexastudillo.measurementreference.infrastructure;

import jakarta.persistence.Column;
import java.math.BigInteger;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CoefficientMappingTest {
    @Test void mappingsMatchTheUnconstrainedNumericColumnsInV3() throws ReflectiveOperationException {
        for (var name : List.of("multiplierNumerator", "offsetNumerator", "denominator")) {
            var field = Tables.Rule.class.getDeclaredField(name);
            assertEquals(BigInteger.class, field.getType());
            assertEquals("numeric", field.getAnnotation(Column.class).columnDefinition(), name);
        }
    }
}
