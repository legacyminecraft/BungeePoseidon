package net.md_5.bungee.api.event;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;
import net.md_5.bungee.api.config.ListenerInfo;
import net.md_5.bungee.api.plugin.Cancellable;
import net.md_5.bungee.api.plugin.Event;

import java.net.InetSocketAddress;

/**
 * Event called to represent an initial client connection. If this event is
 * cancelled, the connection is closed without a message.
 * <p>
 * This event is called at an early stage of every connection, including server
 * list pings. Handling should be <b>fast</b>.
 */
@Data
@ToString(callSuper = false)
@EqualsAndHashCode(callSuper = false)
public class ClientConnectEvent extends Event implements Cancellable {

    /**
     * Cancelled state.
     */
    private boolean cancelled;
    /**
     * Remote address of the connection. For listeners using the PROXY protocol,
     * this is the address of the client and not of the sending proxy.
     */
    private final InetSocketAddress address;
    /**
     * Listener that accepted the connection.
     */
    private final ListenerInfo listener;
}
