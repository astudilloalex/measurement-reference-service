-- Manifest v1. Explicit namespaces, no identifier derived from a symbol.
CREATE TEMP TABLE seed (
    n int PRIMARY KEY, kind text, core text, ref boolean, name text, symbol text,
    rec20 text, ucum text, a text, b text, d text
) ON COMMIT DROP;
INSERT INTO seed VALUES
    (1, 'COUNT', 'EA', true, 'each', NULL, 'EA', NULL, '1', '0', '1'),
    (2, 'MASS', 'KGM', true, 'kilogram', 'kg', 'KGM', 'kg', '1', '0', '1'),
    (3, 'MASS', 'GRM', false, 'gram', 'g', 'GRM', 'g', '1', '0', '1000'),
    (4, 'MASS', 'LBR', false, 'pound', 'lb', 'LBR', '[lb_av]', '45359237', '0', '100000000'),
    (5, 'VOLUME', 'LTR', true, 'litre', 'L', 'LTR', 'L', '1', '0', '1'),
    (6, 'VOLUME', 'MLT', false, 'millilitre', 'mL', 'MLT', 'mL', '1', '0', '1000'),
    (7, 'LENGTH', 'MTR', true, 'metre', 'm', 'MTR', 'm', '1', '0', '1'),
    (8, 'LENGTH', 'KMT', false, 'kilometre', 'km', 'KMT', 'km', '1000', '0', '1'),
    (9, 'LENGTH', 'SMI', false, 'international mile', 'mi', 'SMI', '[mi_i]', '1609344', '0', '1000'),
    (10, 'TIME', 'SEC', true, 'second', 's', 'SEC', 's', '1', '0', '1'),
    (11, 'TIME', 'MIN', false, 'minute', 'min', 'MIN', 'min', '60', '0', '1'),
    (12, 'TIME', 'HUR', false, 'hour', 'h', 'HUR', 'h', '3600', '0', '1'),
    (13, 'TEMPERATURE', 'KEL', true, 'kelvin', 'K', 'KEL', 'K', '1', '0', '1'),
    (14, 'TEMPERATURE', 'CEL', false, 'degree Celsius', '°C', 'CEL', 'Cel', '100', '27315', '100'),
    (15, 'TEMPERATURE', 'FAH', false, 'degree Fahrenheit', '°F', 'FAH', '[degF]', '100', '45967', '180'),
    (16, 'SPEED', 'MTS', true, 'metre per second', 'm/s', 'MTS', 'm/s', '1', '0', '1'),
    (17, 'SPEED', 'KMH', false, 'kilometre per hour', 'km/h', 'KMH', 'km/h', '5', '0', '18'),
    (18, 'POWER', 'WTT', true, 'watt', 'W', 'WTT', 'W', '1', '0', '1'),
    (19, 'POWER', 'KWT', false, 'kilowatt', 'kW', 'KWT', 'kW', '1000', '0', '1'),
    (20, 'ENERGY', 'JOU', true, 'joule', 'J', 'JOU', 'J', '1', '0', '1'),
    (21, 'ENERGY', 'KWH', false, 'kilowatt hour', 'kWh', 'KWH', NULL, '3600000', '0', '1');

CREATE FUNCTION pg_temp.seed_id(series int, n int) RETURNS uuid LANGUAGE sql AS $$
    SELECT ('019b76da-a800-7000-800' || series || '-' || lpad(n::text,12,'0'))::uuid
$$;
CREATE TEMP VIEW publication AS
SELECT *, '2026-01-01T00:00:00Z'::timestamptz AS published, 'catalog-v1' AS actor FROM seed;

INSERT INTO quantity_kinds
SELECT pg_temp.seed_id(1,n), kind, initcap(kind), kind='TEMPERATURE', published, actor, published, actor
FROM publication WHERE ref;
INSERT INTO measurement_units
SELECT pg_temp.seed_id(2,n), k.id, p.name, symbol, ref, true, published, actor, published, actor
FROM publication p JOIN quantity_kinds k ON k.code=p.kind;
INSERT INTO unit_codes
SELECT pg_temp.seed_id(series,n), pg_temp.seed_id(2,n), system, spelling, preferred, true,
       provenance, published, actor, published, actor
FROM publication CROSS JOIN LATERAL (VALUES
    (3,'CORE',core,true,'CORE v1'),
    (4,'UNECE_REC20',rec20,true,'UNECE Recommendation 20 revision 11e'),
    (5,'UCUM_CS',ucum,true,'UCUM 2.2'),
    (6,'CORE', 'KG', false,'CORE v1 alias')
) AS codes(series,system,spelling,preferred,provenance)
WHERE spelling IS NOT NULL AND (series<>6 OR core='KGM');
INSERT INTO unit_conversion_rules
SELECT pg_temp.seed_id(7,n), pg_temp.seed_id(2,n), published,
       check_coefficient(a), check_coefficient(b), check_coefficient(d),
       'CORE v1 / SI Brochure 9th edition / NIST HB44 2026 Appendix C', published, actor
FROM publication;
SELECT validate_catalog();
