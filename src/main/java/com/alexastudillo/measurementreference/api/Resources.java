package com.alexastudillo.measurementreference.api;

import com.alexastudillo.measurementreference.domain.*;
import com.alexastudillo.measurementreference.application.*;
import io.smallrye.mutiny.Uni;
import java.time.*;
import java.util.*;
import com.fasterxml.jackson.databind.*;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import io.quarkus.runtime.annotations.RegisterForReflection;

@Path("/api/v1")
@Produces(MediaType.APPLICATION_JSON)
@RegisterForReflection(targets={Resources.ResolvedUnit.class,Resources.QuantityKind.class,Identifier.class,
    Measurements.Check.class,Measurements.Batch.class,Conversion.Result.class})
public class Resources {
    @Inject Measurements service;
    @Inject Envelopes responses;
    @Inject ObjectMapper mapper;

    public record ResolvedUnit(Identifier identifier,String preferredCoreCode,String quantityKind,
                               String name,String symbol,boolean active,boolean conversionAvailable) {
        static ResolvedUnit from(Entry e) {
            var u=e.unit();
            return new ResolvedUnit(e.identifier(),u.preferredCoreCode(),u.kind().code(),u.name(),u.symbol(),
                e.active(),e.conversionAvailable());
        }
    }

    public record QuantityKind(String code,String name,boolean requiresValueType,String referenceCoreCode) {
        static QuantityKind from(Kind k) {
            return new QuantityKind(k.code(),k.name(),k.requiresValueType(),k.referenceCoreCode());
        }
    }

    @GET @Path("measurement-units/resolve")
    public Uni<Response> resolve(@Context UriInfo uri) {
        var inputs = new Inputs(uri.getQueryParameters());
        return service.resolve(new Identifier(inputs.read("system",null),inputs.read("code",null)))
            .map(entry -> responses.ok("MEASUREMENT_UNIT_RESOLVED",ResolvedUnit.from(entry)));
    }

    @GET @Path("measurement-units/list")
    public Uni<Response> units(@Context UriInfo uri) {
        var filter = new Inputs(uri.getQueryParameters()).filter();
        return service.store().units(filter,service.now()).map(page ->
            responses.page("MEASUREMENT_UNITS_LISTED",page,page.items().stream().map(ResolvedUnit::from).toList()));
    }

    @GET @Path("quantity-kinds/list")
    public Uni<Response> kinds(@Context UriInfo uri) {
        return service.store().kinds(new Inputs(uri.getQueryParameters()).filter()).map(page ->
            responses.page("QUANTITY_KINDS_LISTED",page,page.items().stream().map(QuantityKind::from).toList()));
    }

    @POST @Path("measurement-units/validate") @Consumes(MediaType.APPLICATION_JSON)
    public Uni<Response> validate(String input) {
        return service.validate(Inputs.items(parse(input))).map(batch -> responses.ok("MEASUREMENT_UNITS_VALIDATED",batch));
    }

    @POST @Path("measurements/convert") @Consumes(MediaType.APPLICATION_JSON)
    public Uni<Response> convert(String input) {
        var body=parse(input);
        return service.convert(Inputs.key(body.path("from"),"from."),Inputs.key(body.path("to"),"to."),
            Inputs.calculation(body)).map(result -> responses.ok("MEASUREMENT_CONVERTED",result));
    }

    private JsonNode parse(String input) {
        if (input == null) throw Problem.invalid("body");
        try {
            var node = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).readTree(input);
            if (node == null || !node.isObject()) throw Problem.invalid("body");
            return node;
        } catch (java.io.IOException e) { throw Problem.invalid("body"); }
    }
}
