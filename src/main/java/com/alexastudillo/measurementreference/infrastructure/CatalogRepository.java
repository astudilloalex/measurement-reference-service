package com.alexastudillo.measurementreference.infrastructure;

import com.alexastudillo.measurementreference.domain.*;
import com.alexastudillo.measurementreference.application.*;
import io.smallrye.mutiny.Uni;
import java.time.*;
import java.util.*;
import io.micrometer.core.instrument.MeterRegistry;
import io.quarkus.hibernate.reactive.panache.*;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.math.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@ApplicationScoped
public class CatalogRepository implements Store, PanacheRepositoryBase<Tables.Measure,UUID> {
    @Inject MeterRegistry metrics;

    public Uni<Map<Identifier,Entry>> lookup(Set<Identifier> keys,Instant instant) {
        if (keys.isEmpty() || keys.size()>100) throw Problem.invalid("items");
        var args=new HashMap<String,Object>();
        args.put("instant",instant);
        var pairs=new StringJoiner(",");
        int index=0;
        for (var key:keys) {
            pairs.add("(:s"+index+",:c"+index+")");
            args.put("s"+index,key.system());
            args.put("c"+index,key.code());
            index++;
        }
        String sql=Sql.ENTRIES+" where (c.code_system,c.code) in ("+pairs+")";
        return rows(sql,args).map(list -> list.stream().map(this::entry)
            .collect(Collectors.toUnmodifiableMap(Entry::identifier,Function.identity())));
    }

    public Uni<Page<Kind>> kinds(Filter f) {
        return rows(Sql.page(Sql.KINDS,"kind,kid"),parameters(f)).map(list -> page(list,f,this::kind));
    }

    public Uni<Page<Entry>> units(Filter f,Instant instant) {
        var args=parameters(f);
        args.put("instant",instant);
        args.put("active",f.active());
        String sql=Sql.ENTRIES+" where c.id=p.id and u.is_active=:active";
        if (f.kind()!=null) {
            sql+=" and k.code=:kind";
            args.put("kind",f.kind());
        }
        return rows(Sql.page(sql,"kind,preferred,uid"),args).map(list -> page(list,f,this::entry));
    }

    private Map<String,Object> parameters(Filter f) {
        var args=new HashMap<String,Object>();
        args.put("size",f.limit());
        args.put("start",f.offset());
        return args;
    }

    private <T> Page<T> page(List<Object[]> rows,Filter filter,Function<Object[],T> mapper) {
        var first=rows.getFirst();
        int total=Math.toIntExact(((Number)first[first.length-1]).longValue());
        return new Page<>(rows.stream().filter(row->row[0]!=null).map(mapper).toList(),total,filter.limit());
    }

    public Uni<Boolean> ready() {
        return rows(Sql.READY,Map.of()).map(list -> (boolean)list.getFirst()[0]);
    }

    private Uni<List<Object[]>> rows(String sql,Map<String,Object> args) {
        return Panache.withSession(() -> Panache.getSession().chain(session -> {
            var query=session.createNativeQuery(sql,Object[].class);
            args.forEach(query::setParameter);
            metrics.counter("measurement.store.read").increment();
            return query.getResultList();
        })).ifNoItem().after(Duration.ofSeconds(2)).fail()
            .onFailure(io.smallrye.mutiny.TimeoutException.class)
            .invoke(() -> metrics.counter("measurement.store.timeout").increment())
            .onFailure(CatalogRepository::unavailable).transform(e -> new Problem("REFERENCE_STORE_UNAVAILABLE"));
    }

    static boolean unavailable(Throwable failure) {
        for (Throwable t=failure;t!=null;t=t.getCause()) {
            if (t instanceof io.vertx.pgclient.PgException pg) return storeState(pg.getSqlState());
            if (connectionFailure(t)) return true;
        }
        return false;
    }

    private static boolean storeState(String sqlState) {
        // Connection, authorization, resource exhaustion or operator intervention.
        return sqlState != null && sqlState.matches("(08|28|53|57)...|42501|42P01");
    }

    private static boolean connectionFailure(Throwable t) {
        return t instanceof java.io.IOException || t instanceof io.vertx.core.VertxException
            || t instanceof org.hibernate.exception.JDBCConnectionException
            || t instanceof io.smallrye.mutiny.TimeoutException;
    }

    private Kind kind(Object[] r) {
        return new Kind((UUID)r[0],(String)r[1],(String)r[2],(boolean)r[3],(String)r[4]);
    }

    private Entry entry(Object[] r) {
        var unit=new Unit((UUID)r[5],kind(r),(String)r[10],(String)r[6],(String)r[7],(boolean)r[8],(boolean)r[9]);
        var code=new Identifier((String)r[11],(String)r[12]);
        return new Entry(code,unit,(boolean)r[13],r[14]==null ? null : revision(r));
    }

    private Revision revision(Object[] r) {
        Instant time=r[15] instanceof OffsetDateTime dt ? dt.toInstant() : (Instant)r[15];
        return new Revision((UUID)r[14],time,integer(r[16]),integer(r[17]),integer(r[18]));
    }

    private BigInteger integer(Object value) {
        return ((BigDecimal)value).toBigIntegerExact();
    }
}
