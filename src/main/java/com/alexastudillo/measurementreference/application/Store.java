package com.alexastudillo.measurementreference.application;

import com.alexastudillo.measurementreference.domain.*;
import io.smallrye.mutiny.Uni;
import java.time.*;
import java.util.*;

public interface Store {
    record Page<T>(List<T> items, int total, int limit) {
        public Page { items = List.copyOf(items); }
    }
    record Filter(int page, int limit, String kind, boolean active) {
        public Filter {
            if (limit < 1 || limit > 100) throw Problem.invalid("limit");
            if (page < 0 || (long) page * limit > Integer.MAX_VALUE) throw Problem.invalid("page");
        }
        public int offset() { return page * limit; }
    }

    Uni<Map<Identifier,Entry>> lookup(Set<Identifier> keys, Instant instant);
    Uni<Page<Entry>> units(Filter filter, Instant instant);
    Uni<Page<Kind>> kinds(Filter filter);
    Uni<Boolean> ready();
}
