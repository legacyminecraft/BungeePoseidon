package net.md_5.bungee.api.config;

import lombok.Data;
import lombok.RequiredArgsConstructor;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Class representing the configuration of a server listener. Used for allowing
 * multiple listeners on different ports.
 */
@Data
@RequiredArgsConstructor
public class ListenerInfo {

    /**
     * Host to bind to.
     */
    private final InetSocketAddress host;
    /**
     * Displayed MOTD.
     */
    private final String motd;
    /**
     * Max amount of slots displayed on the ping page.
     */
    private final int maxPlayers;
    /**
     * Max amount of players included in the ping player sample.
     */
    private final int maxSampleSize;
    /**
     * List of servers in order of join attempt. First attempt is the first
     * element, second attempt is the next element, etc etc.
     */
    private final List<String> serverPriority;
    /**
     * Whether reconnect locations will be used, or else the user is simply
     * transferred to the default server on connect.
     */
    private final boolean forceDefault;
    /**
     * Whether to set the local address when connecting to servers.
     */
    private final boolean setLocalAddress;
    /**
     * Whether to support HAProxy PROXY protocol.
     */
    private final boolean proxyProtocol;

    @Deprecated
    public ListenerInfo(InetSocketAddress host, String motd, int maxPlayers, int maxSampleSize, String defaultServer, String fallbackServer, boolean forceDefault, boolean setLocalAddress, boolean proxyProtocol) {
        this(host, motd, maxPlayers, maxSampleSize, new ArrayList<>(new LinkedHashSet<>(Arrays.asList(defaultServer, fallbackServer))), forceDefault, setLocalAddress, proxyProtocol);
    }

    /**
     * Gets the highest priority server to join.
     *
     * @return default server
     * @deprecated replaced by {@link #serverPriority}
     */
    @Deprecated
    public String getDefaultServer() {
        return this.serverPriority.get(0);
    }

    /**
     * Gets the second highest priority server to join, or else the highest
     * priority.
     *
     * @return fallback server
     * @deprecated replaced by {@link #serverPriority}
     */
    @Deprecated
    public String getFallbackServer() {
        return (this.serverPriority.size() > 1) ? this.serverPriority.get(1) : getDefaultServer();
    }
}
