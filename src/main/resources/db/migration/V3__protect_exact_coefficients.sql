-- Preserve the input scale until the integer and precision checks run.
-- Existing positivity, identity, offset and publication guards remain in force.
ALTER TABLE unit_conversion_rules
    ALTER COLUMN multiplier_numerator TYPE numeric,
    ALTER COLUMN offset_numerator TYPE numeric,
    ALTER COLUMN denominator TYPE numeric,
    ADD CONSTRAINT exact_multiplier CHECK (
        multiplier_numerator = trunc(multiplier_numerator) AND abs(multiplier_numerator) < 1e60
    ),
    ADD CONSTRAINT exact_offset CHECK (
        offset_numerator = trunc(offset_numerator) AND abs(offset_numerator) < 1e60
    ),
    ADD CONSTRAINT exact_denominator CHECK (
        denominator = trunc(denominator) AND abs(denominator) < 1e60
    );

SELECT validate_catalog();
