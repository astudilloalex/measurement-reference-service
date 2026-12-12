CREATE SCHEMA external_fixture;
CREATE TABLE external_fixture.protected(id int);
BEGIN;
DO $$
DECLARE
    query text;
BEGIN
    ASSERT (SELECT count(*) FROM quantity_kinds)=9;
    ASSERT (SELECT count(*) FROM measurement_units)=21;
    ASSERT (SELECT count(*) FROM unit_conversion_rules)=21;
    ASSERT (SELECT count(DISTINCT unit_id)=1 AND count(*)=4 FROM unit_codes WHERE code IN ('KG','kg','KGM'));
    ASSERT NOT EXISTS (SELECT FROM unit_codes WHERE code_system='UCUM_CS' AND code='KG');
    FOREACH query IN ARRAY ARRAY[
        'UPDATE unit_codes SET unit_id=uuidv7()',
        'UPDATE unit_codes SET is_preferred=true WHERE code=''KG''',
        'UPDATE measurement_units SET quantity_kind_id=uuidv7()',
        'UPDATE unit_conversion_rules SET denominator=2',
        'DELETE FROM unit_codes',
        'TRUNCATE unit_codes',
        'UPDATE quantity_kinds SET code=''DURATION'' WHERE code=''TIME''',
        'UPDATE measurement_units SET is_active=false WHERE is_reference',
        'UPDATE measurement_units SET created_by=''  '' WHERE NOT is_reference',
        'UPDATE unit_codes SET source_reference=chr(9) WHERE code=''KG''',
        'UPDATE unit_codes SET is_preferred=false WHERE code_system=''UCUM_CS''; SELECT validate_catalog()',
        'INSERT INTO unit_conversion_rules SELECT uuidv7(),unit_id,now()+interval ''1 day'',2,0,1,''test'',now(),''test'' FROM unit_codes WHERE code=''KGM''',
        'INSERT INTO unit_conversion_rules SELECT uuidv7(),unit_id,now()+interval ''1 day'',0,0,1,''test'',now(),''test'' FROM unit_codes WHERE code=''GRM''',
        'INSERT INTO unit_conversion_rules SELECT uuidv7(),unit_id,now()+interval ''1 day'',1,0,-1,''test'',now(),''test'' FROM unit_codes WHERE code=''GRM''',
        'SELECT check_coefficient(''1.2'')',
        'SELECT check_coefficient(repeat(''9'',61))',
        'UPDATE unit_codes SET is_active=false WHERE code=''KGM''; SELECT validate_catalog()',
        'INSERT INTO quantity_kinds(code,name,created_at,created_by,updated_at,updated_by) VALUES (''TEST'',''Test'',now(),''test'',now(),''test''); SELECT validate_catalog()',
        'INSERT INTO unit_conversion_rules SELECT uuidv7(),unit_id,now()+interval ''1 day'',1,1,1,''test'',now(),''test'' FROM unit_codes WHERE code=''GRM''',
        'INSERT INTO unit_conversion_rules SELECT uuidv7(),unit_id,now()-interval ''1 day'',1,0,1,''test'',now(),''test'' FROM unit_codes WHERE code=''GRM'''
    ] LOOP
        BEGIN
            EXECUTE query;
            ASSERT false, query;
        EXCEPTION WHEN integrity_constraint_violation OR raise_exception THEN NULL;
        END;
    END LOOP;
END $$;
-- Exercise direct assignments with no helper. Fahrenheit accepts signed offsets,
-- so a nonzero offset cannot be rejected by the unrelated semantic guard.
DO $$
DECLARE
    fahrenheit uuid;
    bad record;
    accepted text[] := '{}';
BEGIN
    SELECT unit_id INTO STRICT fahrenheit FROM unit_codes WHERE code_system='CORE' AND code='FAH';
    FOR bad IN SELECT * FROM (VALUES
        ('fractional A', 1.5, 0, 1),
        ('fractional B', 1, -0.25, 1),
        ('fractional D', 1, 0, 1.1),
        ('fine fraction', 1, 1e-90, 1),
        ('oversized A', 1e60, 0, 1),
        ('oversized B', 1, -1e60, 1),
        ('oversized D', 1, 0, 1e60),
        ('infinite A', 'Infinity'::numeric, 0, 1),
        ('infinite B', 1, '-Infinity'::numeric, 1),
        ('undefined D', 1, 0, 'NaN'::numeric)
    ) AS cases(label, a, b, d)
    LOOP
        BEGIN
            INSERT INTO unit_conversion_rules(unit_id,valid_from,multiplier_numerator,
                                              offset_numerator,denominator,source_reference,created_at,created_by)
            VALUES (fahrenheit,now()+interval '2 days',bad.a,bad.b,bad.d,'fixture',now(),'test');
            -- Undo even an incorrectly accepted row before testing the next case.
            RAISE EXCEPTION USING ERRCODE='PT001';
        EXCEPTION
            WHEN SQLSTATE 'PT001' THEN accepted := array_append(accepted, bad.label);
            WHEN check_violation THEN NULL;
        END;
    END LOOP;
    ASSERT cardinality(accepted)=0, 'Invalid coefficients accepted: ' || array_to_string(accepted, ', ');
END $$;
-- Confirm all three columns preserve the full 60-digit integer range.
DO $$
DECLARE
    edge numeric := repeat('9',60)::numeric;
    stored unit_conversion_rules%ROWTYPE;
BEGIN
    ASSERT (SELECT count(*)=3 FROM information_schema.columns
            WHERE table_schema='public' AND table_name='unit_conversion_rules'
            AND column_name IN ('multiplier_numerator','offset_numerator','denominator')
            AND data_type='numeric' AND numeric_scale IS NULL AND numeric_precision IS NULL),
           'Fixed numeric scale still coerces coefficients';
    INSERT INTO unit_conversion_rules(unit_id,valid_from,multiplier_numerator,
                                      offset_numerator,denominator,source_reference,created_at,created_by)
    SELECT unit_id,now()+interval '2 days',edge,-edge,edge,'fixture',now(),'test'
    FROM unit_codes WHERE code_system='CORE' AND code='FAH'
    RETURNING * INTO STRICT stored;
    ASSERT (stored.multiplier_numerator,stored.offset_numerator,stored.denominator) = (edge,-edge,edge);
END $$;

-- Check the effective interval with both revisions present in the same snapshot.
DO $$
DECLARE
    boundary timestamptz := current_timestamp + interval '1 day';
    unit uuid;
    previous uuid;
    next_id uuid;
    sample record;
BEGIN
    SELECT unit_id INTO STRICT unit FROM unit_codes WHERE code_system='CORE' AND code='GRM';
    SELECT id INTO STRICT previous FROM unit_conversion_rules WHERE unit_id=unit;
    INSERT INTO unit_conversion_rules(unit_id,valid_from,multiplier_numerator,denominator,
                                      source_reference,created_at,created_by)
    VALUES (unit,boundary,2,1000,'fixture',current_timestamp,'test') RETURNING id INTO next_id;
    FOR sample IN SELECT * FROM (VALUES
        (boundary - interval '1 microsecond',previous),
        (boundary,next_id),
        (boundary + interval '1 microsecond',next_id)
    ) AS cuts(instant,expected)
    LOOP
        ASSERT (SELECT id FROM unit_conversion_rules
                WHERE unit_id=unit AND valid_from<=sample.instant
                ORDER BY valid_from DESC LIMIT 1)=sample.expected;
    END LOOP;
END $$;
ROLLBACK;
DO $$
BEGIN
    ASSERT (SELECT count(*) FROM unit_conversion_rules)=21;
END $$;
