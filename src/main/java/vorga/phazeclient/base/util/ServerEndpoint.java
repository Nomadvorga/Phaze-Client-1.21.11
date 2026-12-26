package vorga.phazeclient.base.util;

import com.google.common.net.HostAndPort;
import java.util.Locale;

/** Rules compare hosts. A world belongs to a host and a port. No DNS lookups. */
public record ServerEndpoint(String host, String worldAddress) {
    static final ServerEndpoint NONE = new ServerEndpoint("", "");
    private static final int DEFAULT_PORT = 25565;

    public static ServerEndpoint parse(String address) {
        if (address == null || address.isBlank()) return NONE;
        try {
            HostAndPort parsed = HostAndPort.fromString(address.trim().toLowerCase(Locale.ROOT));
            return of(parsed.getHost(), parsed.getPortOrDefault(DEFAULT_PORT));
        } catch (IllegalArgumentException invalid) {
            return NONE;
        }
    }

    static ServerEndpoint of(String host, int port) {
        if (host.isBlank() || port < 1 || port > 65535) return NONE;
        String address = host.indexOf(':') < 0 ? host : "[" + host + "]";
        if (port != DEFAULT_PORT) address += ":" + port;
        return new ServerEndpoint(host, address);
    }
}
