package sk.testlab.cvicenie09.api;

/** Stav jedného produktu načítaný zo skutočného HTTP API. Ceny sú celé centy. */
public record ProductSnapshot(String sku, String name, long priceCents, int stock) {}
