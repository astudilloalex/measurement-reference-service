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
