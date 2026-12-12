package com.alexastudillo.measurementreference.infrastructure;

final class Sql {
    static final String REFERENCE = """
        join measurement_units ref on ref.quantity_kind_id=k.id and ref.is_reference
        join unit_codes rc on rc.unit_id=ref.id and rc.is_preferred and rc.code_system='CORE'
        """;
    static final String FAMILY = """
        select k.id as kid,k.code as kind,k.name as family,k.requires_value_type,rc.code as reference_code
        """;
    static final String KINDS = FAMILY + " from quantity_kinds k " + REFERENCE;
    static final String ENTRIES = FAMILY + """
        ,u.id as uid,u.name as unit_name,u.symbol,u.is_active,u.is_reference,p.code as preferred,
         c.code_system,c.code,c.is_active as code_active,r.id as rid,r.valid_from,
         r.multiplier_numerator,r.offset_numerator,r.denominator
        from unit_codes c
        join measurement_units u on u.id=c.unit_id
        join unit_codes p on p.unit_id=u.id and p.code_system='CORE' and p.is_preferred
        join quantity_kinds k on k.id=u.quantity_kind_id
        """ + REFERENCE + """
        left join lateral (
            select * from unit_conversion_rules rule
            where rule.unit_id=u.id and rule.valid_from<=:instant
            order by rule.valid_from desc limit 1
        ) r on true
        """;

    // A totals row survives even when OFFSET passes the last match.
    static String page(String query,String order) {
        return """
            with matches as (%s), slice as (
                select * from matches order by %s limit :size offset :start
            )
            select slice.*, totals.n from (select count(*) as n from matches) totals
            left join slice on true order by %s
            """.formatted(query,order,order);
    }

    // Check the V3 guards without granting runtime access to Flyway history.
    // The reference probe remains independent of the number of aliases and revisions.
    static final String READY = """
        select count(*)=9 and (
            select count(*)=3 from pg_catalog.pg_constraint
            where conrelid=cast('unit_conversion_rules' as regclass)
              and contype='c' and convalidated
              and conname in ('exact_multiplier','exact_offset','exact_denominator')
        ) as healthy, 1 as marker
        from quantity_kinds k
        """ + REFERENCE + """
        join lateral (
            select multiplier_numerator,offset_numerator,denominator
            from unit_conversion_rules where unit_id=ref.id and valid_from<=current_timestamp
            order by valid_from desc limit 1
        ) r on true
        where k.code in ('COUNT','MASS','VOLUME','LENGTH','TIME','TEMPERATURE','SPEED','POWER','ENERGY')
        and rc.is_active and ref.is_active and r.multiplier_numerator=1
        and r.offset_numerator=0 and r.denominator=1
        """;
}
