package com.alexastudillo.measurementreference;

import com.alexastudillo.measurementreference.application.*;
import java.time.*;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;

@Singleton
class Wiring {
    @Produces Measurements measurements(Store store) {
        return new Measurements(store,Clock.systemUTC());
    }
}
