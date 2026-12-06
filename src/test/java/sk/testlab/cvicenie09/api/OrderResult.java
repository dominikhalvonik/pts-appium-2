package sk.testlab.cvicenie09.api;

/** Nové vytvorenie má HTTP 201/replayed=false, opakovanie rovnakého kľúča 200/true. */
public record OrderResult(int httpStatus, boolean replayed, OrderSnapshot order) {}
