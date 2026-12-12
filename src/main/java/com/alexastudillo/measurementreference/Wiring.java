package com.alexastudillo.measurementreference;

import com.alexastudillo.measurementreference.domain.*;
import com.alexastudillo.measurementreference.application.*;
import io.smallrye.mutiny.Uni;
import java.time.*;
import java.util.*;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;

@Singleton
class Wiring {
    @Produces Measurements measurements(Store store) {
        return new Measurements(store,Clock.systemUTC());
    }
}
