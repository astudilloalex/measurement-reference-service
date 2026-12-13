CREATE TABLE quantity_kinds (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    code varchar(64) COLLATE "C" UNIQUE NOT NULL CHECK (code ~ '^[A-Z][A-Z0-9_]*$'),
    name varchar(150) NOT NULL CHECK (name ~ '[^[:space:]]'),
    requires_value_type boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL, created_by varchar(255) NOT NULL CHECK (created_by ~ '[^[:space:]]'),
    updated_at timestamptz NOT NULL, updated_by varchar(255) NOT NULL CHECK (updated_by ~ '[^[:space:]]')
);

CREATE TABLE measurement_units (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    quantity_kind_id uuid NOT NULL REFERENCES quantity_kinds ON UPDATE RESTRICT ON DELETE RESTRICT,
    name varchar(150) NOT NULL CHECK (name ~ '[^[:space:]]'),
    symbol varchar(64),
    is_reference boolean NOT NULL DEFAULT false CHECK (NOT is_reference OR is_active),
    is_active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL, created_by varchar(255) NOT NULL CHECK (created_by ~ '[^[:space:]]'),
    updated_at timestamptz NOT NULL, updated_by varchar(255) NOT NULL CHECK (updated_by ~ '[^[:space:]]')
);
CREATE INDEX units_page ON measurement_units(quantity_kind_id, is_active, id);
CREATE UNIQUE INDEX one_reference ON measurement_units(quantity_kind_id) WHERE is_reference;

CREATE TABLE unit_codes (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    unit_id uuid NOT NULL REFERENCES measurement_units ON UPDATE RESTRICT ON DELETE RESTRICT,
    code_system varchar(32) COLLATE "C" NOT NULL CHECK (code_system !~ '(^[[:space:]]|[[:space:]]$|[[:cntrl:]])' AND code_system <> ''),
    code varchar(255) COLLATE "C" NOT NULL CHECK (code !~ '(^[[:space:]]|[[:space:]]$|[[:cntrl:]])' AND code <> ''),
    is_preferred boolean NOT NULL DEFAULT false,
    is_active boolean NOT NULL DEFAULT true,
    source_reference text NOT NULL CHECK (source_reference ~ '[^[:space:]]'),
    created_at timestamptz NOT NULL, created_by varchar(255) NOT NULL CHECK (created_by ~ '[^[:space:]]'),
    updated_at timestamptz NOT NULL, updated_by varchar(255) NOT NULL CHECK (updated_by ~ '[^[:space:]]'),
    UNIQUE(code_system, code),
    CHECK (code_system <> 'CORE' OR code ~ '^[A-Za-z0-9_][A-Za-z0-9_.-]{0,15}$')
);
CREATE INDEX code_by_unit ON unit_codes(unit_id, code_system);
CREATE UNIQUE INDEX one_preferred ON unit_codes(unit_id, code_system) WHERE is_preferred;

CREATE TABLE unit_conversion_rules (
    id uuid PRIMARY KEY DEFAULT uuidv7(),
    unit_id uuid NOT NULL REFERENCES measurement_units ON UPDATE RESTRICT ON DELETE RESTRICT,
    valid_from timestamptz NOT NULL,
    multiplier_numerator numeric(60,0) NOT NULL CHECK (multiplier_numerator > 0 AND multiplier_numerator <> 'NaN'),
    offset_numerator numeric(60,0) NOT NULL DEFAULT 0 CHECK (offset_numerator <> 'NaN'),
    denominator numeric(60,0) NOT NULL CHECK (denominator > 0 AND denominator <> 'NaN'),
    source_reference text NOT NULL CHECK (source_reference ~ '[^[:space:]]'),
    created_at timestamptz NOT NULL, created_by varchar(255) NOT NULL CHECK (created_by ~ '[^[:space:]]'),
    UNIQUE(unit_id, valid_from)
);

-- Validate the original token before PostgreSQL rounds a fixed-scale assignment.
CREATE FUNCTION check_coefficient(token text) RETURNS numeric LANGUAGE plpgsql IMMUTABLE AS $$
BEGIN
    IF token IS NULL OR token !~ '^-?[0-9]{1,60}$' THEN
        RAISE EXCEPTION 'Invalid integer coefficient';
    END IF;
    RETURN token::numeric;
END $$;

CREATE FUNCTION preserve_identity() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' OR TG_TABLE_NAME = 'unit_conversion_rules' OR NEW.id <> OLD.id THEN
        RAISE EXCEPTION 'Published identity or revision is immutable';
    END IF;
    IF TG_TABLE_NAME = 'quantity_kinds' THEN
        IF (NEW.code, NEW.requires_value_type) <> (OLD.code, OLD.requires_value_type) THEN
            RAISE EXCEPTION 'Immutable kind';
        END IF;
    ELSIF TG_TABLE_NAME = 'measurement_units' THEN
        IF OLD.is_reference OR (NEW.quantity_kind_id, NEW.is_reference) <> (OLD.quantity_kind_id, OLD.is_reference) THEN
            RAISE EXCEPTION 'Immutable reference or family';
        END IF;
    ELSIF (NEW.unit_id, NEW.code_system, NEW.code) <> (OLD.unit_id, OLD.code_system, OLD.code) THEN
        RAISE EXCEPTION 'Immutable mapping';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER protect_kind BEFORE UPDATE OR DELETE ON quantity_kinds FOR EACH ROW EXECUTE FUNCTION preserve_identity();
CREATE TRIGGER protect_unit BEFORE UPDATE OR DELETE ON measurement_units FOR EACH ROW EXECUTE FUNCTION preserve_identity();
CREATE TRIGGER protect_code BEFORE UPDATE OR DELETE ON unit_codes FOR EACH ROW EXECUTE FUNCTION preserve_identity();
CREATE TRIGGER protect_rule BEFORE UPDATE OR DELETE ON unit_conversion_rules FOR EACH ROW EXECUTE FUNCTION preserve_identity();
CREATE FUNCTION reject_truncate() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Cannot truncate published definitions';
END $$;
CREATE TRIGGER retain_kinds BEFORE TRUNCATE ON quantity_kinds FOR EACH STATEMENT EXECUTE FUNCTION reject_truncate();
CREATE TRIGGER retain_units BEFORE TRUNCATE ON measurement_units FOR EACH STATEMENT EXECUTE FUNCTION reject_truncate();
CREATE TRIGGER retain_codes BEFORE TRUNCATE ON unit_codes FOR EACH STATEMENT EXECUTE FUNCTION reject_truncate();
CREATE TRIGGER retain_rules BEFORE TRUNCATE ON unit_conversion_rules FOR EACH STATEMENT EXECUTE FUNCTION reject_truncate();


CREATE FUNCTION guard_rule() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    ref boolean;
    typed boolean;
    latest timestamptz;
BEGIN
    SELECT u.is_reference, k.requires_value_type INTO ref, typed
    FROM measurement_units u JOIN quantity_kinds k ON k.id=u.quantity_kind_id
    WHERE u.id=NEW.unit_id FOR UPDATE OF u;
    IF ref AND (NEW.multiplier_numerator, NEW.offset_numerator, NEW.denominator) <> (1,0,1) THEN
        RAISE EXCEPTION 'Expected identity';
    END IF;
    IF NOT typed AND NEW.offset_numerator <> 0 THEN RAISE EXCEPTION 'Unexpected offset'; END IF;
    SELECT max(valid_from) INTO latest FROM unit_conversion_rules WHERE unit_id=NEW.unit_id;
    IF latest IS NOT NULL AND (NEW.valid_from <= latest OR NEW.valid_from < current_timestamp) THEN
        RAISE EXCEPTION 'Backdated revision';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER validate_rule BEFORE INSERT ON unit_conversion_rules FOR EACH ROW EXECUTE FUNCTION guard_rule();

CREATE FUNCTION validate_catalog() RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT FROM quantity_kinds k WHERE NOT EXISTS (
        SELECT FROM measurement_units u JOIN unit_conversion_rules r ON r.unit_id=u.id
        WHERE u.quantity_kind_id=k.id AND u.is_reference AND r.valid_from <= current_timestamp
    )) THEN RAISE EXCEPTION 'Missing effective reference'; END IF;
    IF EXISTS (SELECT FROM measurement_units u WHERE NOT EXISTS (
        SELECT FROM unit_codes c WHERE c.unit_id=u.id AND c.code_system='CORE'
        AND c.is_preferred AND (c.is_active OR NOT u.is_active)
    )) THEN RAISE EXCEPTION 'Missing preferred CORE'; END IF;
    IF EXISTS (SELECT FROM unit_codes GROUP BY unit_id, code_system HAVING NOT bool_or(is_preferred))
        THEN RAISE EXCEPTION 'Missing preferred spelling'; END IF;
END $$;
REVOKE EXECUTE ON ALL FUNCTIONS IN SCHEMA public FROM PUBLIC;
GRANT SELECT ON quantity_kinds, measurement_units, unit_codes, unit_conversion_rules TO measurement_reference_runtime;
SELECT validate_catalog();
