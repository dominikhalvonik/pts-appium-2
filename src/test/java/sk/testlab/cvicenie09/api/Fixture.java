package sk.testlab.cvicenie09.api;

/**
 * Vlastní iba priestor vytvorený konkrétnym volaním POST /testing/fixtures.
 * close() nevyhľadáva ani neodstraňuje cudzie run-* priestory a nikdy nemaže demo.
 */
public final class Fixture implements AutoCloseable {
    private final ShopApi owner;
    private final String workspaceCode;
    private final String email;
    private final String password;
    private final ShopApi api;
    private boolean closed;

    Fixture(ShopApi owner, String workspaceCode, String email, String password, ShopApi api) {
        this.owner = owner;
        this.workspaceCode = workspaceCode;
        this.email = email;
        this.password = password;
        this.api = api;
    }

    public String workspaceCode() { return workspaceCode; }
    public String email() { return email; }
    public String password() { return password; }

    public ShopApi api() {
        if (closed) throw new IllegalStateException("Testovací priestor už bol uzavretý.");
        return api;
    }

    @Override public synchronized void close() {
        if (closed) return;
        // Jediný pokus. Chyba cleanupu zostane viditeľná; žiadne skryté HTTP retry.
        closed = true;
        owner.deleteOwnedFixture(workspaceCode);
    }

    @Override public String toString() {
        return "Fixture[workspaceCode=" + workspaceCode + ", email=" + email
            + ", password=[redacted], token=[redacted]]";
    }
}
