package com.alexastudillo.measurementreference.api;

import com.alexastudillo.measurementreference.domain.*;
import com.alexastudillo.measurementreference.application.*;
import io.smallrye.mutiny.Uni;
import java.time.*;
import java.util.*;
import com.alexastudillo.api.response.contract.*;
import com.alexastudillo.api.response.infrastructure.quarkus.ResponseManager;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import jakarta.ws.rs.ext.*;

@Provider
public class Envelopes implements ExceptionMapper<Throwable> {
    @Inject ResponseManager manager;

    record Code(String getCode, int getStatus) implements ApiResponseCode {}

    Response ok(String code, Object data) {
        return Response.ok(manager.customResponse(new Code(code,200),data)).build();
    }

    Response page(String code, Store.Page<?> page, List<?> data) {
        int pages = Math.ceilDiv(page.total(),page.limit());
        var result = manager.paginatedResponse(data,new PaginationMetadata(null,null,page.total(),pages,data.size()));
        result.setCode(code);
        return Response.ok(result).build();
    }

    ApiResponse<Void> error(int status, String code, String field) {
        var key = new Code(code,status);
        if (field == null) return manager.error(key);
        return manager.error(key,List.of(new ApiErrorDetail(field,"invalid")));
    }

    @Override public Response toResponse(Throwable failure) {
        var result = map(failure);
        return Response.status(result.getStatus()).type(MediaType.APPLICATION_JSON).entity(result).build();
    }

    private ApiResponse<Void> map(Throwable failure) {
        if (failure instanceof Problem p) return error(status(p.getMessage()),p.getMessage(),p.field);
        if (failure instanceof WebApplicationException e) return framework(e.getResponse().getStatus());
        org.jboss.logging.Logger.getLogger(Envelopes.class).error("Unexpected request failure");
        return error(500,"INTERNAL_ERROR",null);
    }

    private ApiResponse<Void> framework(int status) {
        return switch(status) {
            case 400 -> error(400,"validation-error","body");
            case 405 -> error(405,"METHOD_NOT_ALLOWED",null);
            case 415 -> error(415,"UNSUPPORTED_MEDIA_TYPE",null);
            default -> error(status,"HTTP_ERROR",null);
        };
    }

    private int status(String code) {
        return switch(code) {
            case "validation-error" -> 400;
            case "UNKNOWN_UNIT" -> 404;
            case "REFERENCE_STORE_UNAVAILABLE" -> 503;
            default -> 422;
        };
    }
}
