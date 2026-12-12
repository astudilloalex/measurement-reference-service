package com.alexastudillo.measurementreference.domain;

import java.util.*;
import java.math.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ConversionTest {
    final Map<Identifier,Entry> catalog = Fixture.catalog();
    Entry get(String key) { return catalog.get(new Identifier("CORE",key)); }
    Conversion.Result run(String x,String pair,Precision precision,String type) {
        return new Conversion(x,precision,type,null).apply(get(pair.split(" ")[0]),get(pair.split(" ")[1]));
    }
    @Test void exactArithmetic() {
        assertEquals("0.0167",run("1","MIN HUR",Precision.parse(4,"HALF_UP"),null).value());
        assertTrue(run("1","MIN HUR",Precision.parse(4,"HALF_UP"),null).rounded());
        fails("ROUNDING_REQUIRED", "1","MIN HUR",null);
        assertFalse(run("90","MIN HUR",Precision.parse(2,"UNNECESSARY"),null).rounded());
        for(String sample : List.of("90 MIN HUR 1.50","2.75 KGM GRM 2750","1 LBR KGM 0.45359237",
            "10 SMI KMT 16.09344","72 KMH MTS 20","1 KWH JOU 3600000","1000 MLT LTR 1","-0 KG KGM 0")) {
            String[] a=sample.split(" ");
            assertEquals(a[3],run(a[0],a[1]+" "+a[2],Precision.parse(new BigDecimal(a[3]).scale(),"UNNECESSARY"),null).value());
        }
    }
    @Test void boundaries() {
        for(var bad : List.of("+1"," 1","1e2","0.","NaN",".2","1,0","9".repeat(61),"0."+"0".repeat(31)))
            assertThrows(Problem.class,()->run(bad,"EA EA",Precision.parse(0,"DOWN"),null));
        var max="9".repeat(30)+"."+"0".repeat(30);
        assertEquals(max,run(max,"KMH KMH",Precision.parse(30,"DOWN"),null).value());
    }

    @Test void signedTiesAcrossRoundingModes() {
        for(var mode:RoundingMode.values()) for(var x:List.of("-2.5","2.5")) {
            if(mode==RoundingMode.UNNECESSARY) fails("ROUNDING_REQUIRED",x,"EA EA",null);
            else assertEquals(new BigDecimal(x).setScale(0,mode).toPlainString(),run(x,"EA EA",Precision.parse(0,mode.name()),null).value());
        }
    }

    @Test void exactMassRoundTrips() {
        for(int n=-100;n<=100;n++) {
            var grams=run(""+n,"KG GRM",Precision.parse(0,"UNNECESSARY"),null);
            assertEquals(""+n,run(grams.value(),"GRM KG",Precision.parse(0,"UNNECESSARY"),null).value());
        }
    }
    void fails(String code,String x,String pair,String type) {
        assertEquals(code,assertThrows(Problem.class,()->run(x,pair,Precision.parse(0,"UNNECESSARY"),type)).getMessage());
    }
    @Test void semantics() {
        assertEquals("68",run("20","CEL FAH",Precision.parse(0,"UP"),"POINT").value());
        assertEquals("36",run("20","CEL FAH",Precision.parse(0,"UP"),"INTERVAL").value());
        assertEquals("-20",run("-36","FAH CEL",Precision.parse(0,"UP"),"INTERVAL").value());
        assertEquals("-40",run("-40","CEL FAH",Precision.parse(0,"UP"),"POINT").value());
        assertEquals("0",run("32","FAH CEL",Precision.parse(0,"UP"),"POINT").value());
        assertEquals("0",run("-459.67","FAH KEL",Precision.parse(0,"UP"),"POINT").value());
        assertEquals("0",run("-273.15","CEL KEL",Precision.parse(0,"UP"),"POINT").value());
        fails("VALUE_OUT_OF_RANGE","-273.15001","CEL KEL","POINT");
        fails("validation-error","0","KEL KEL",null);
        fails("validation-error","0","KG KG","POINT");
        fails("INCOMPATIBLE_QUANTITY_KINDS","1","KWT KWH",null);
        fails("INCOMPATIBLE_QUANTITY_KINDS","1","LTR KGM",null);
        var kg=get("KG");
        catalog.put(kg.identifier(),new Entry(kg.identifier(),kg.unit(),true,null));
        fails("UNSUPPORTED_CONVERSION","0","KG KG",null);
        catalog.put(kg.identifier(),new Entry(kg.identifier(),kg.unit(),false,null));
        fails("INACTIVE_UNIT","0","KG CEL",null);
        fails("UNKNOWN_UNIT","0","KG X",null);
    }
}
