package net.md_5.bungee.api.event;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;
import net.md_5.bungee.api.config.ServerInfo;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.plugin.Cancellable;
import net.md_5.bungee.api.plugin.Event;

/**
 * Represents a player getting kicked from a server.
 */
@Data
@ToString(callSuper = false)
@EqualsAndHashCode(callSuper = false)
public class ServerKickEvent extends Event implements Cancellable {

    /**
     * Cancelled status.
     */
    private boolean cancelled;
    /**
     * Player being kicked.
     */
    private final ProxiedPlayer player;
    /**
     * The server the player was kicked from, should be used in preference to
     * {@link ProxiedPlayer#getServer()}.
     */
    private final ServerInfo kickedFrom;
    /**
     * Kick reason.
     */
    private String kickReason;
    /**
     * Server to send player to if this event is cancelled.
     */
    private ServerInfo cancelServer;
    /**
     * State in which the kick occured.
     */
    private State state;

    public enum State {

        CONNECTING, CONNECTED, UNKNOWN;
    }

    @Deprecated
    public ServerKickEvent(ProxiedPlayer player, String kickReason, ServerInfo cancelServer) {
        this(player, kickReason, cancelServer, State.UNKNOWN);
    }

    @Deprecated
    public ServerKickEvent(ProxiedPlayer player, String kickReason, ServerInfo cancelServer, State state) {
        this(player, (player.getServer() != null) ? player.getServer().getInfo() : null, kickReason, cancelServer, state);
    }

    public ServerKickEvent(ProxiedPlayer player, ServerInfo kickedFrom, String kickReason, ServerInfo cancelServer, State state) {
        this.player = player;
        this.kickedFrom = kickedFrom;
        this.kickReason = kickReason;
        this.cancelServer = cancelServer;
        this.state = state;
    }
}
