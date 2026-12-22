package net.md_5.bungee.protocol.packet;

import io.netty.buffer.ByteBuf;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

@Getter
@ToString
@EqualsAndHashCode(callSuper = false)
public class Packet6ATransaction extends DefinedPacket {

    private byte windowId;
    private short actionId;
    private boolean accepted;

    private Packet6ATransaction() {
        super(0x6A);
    }

    public Packet6ATransaction(byte windowId, short actionId, boolean accepted) {
        this();
        this.windowId = windowId;
        this.actionId = actionId;
        this.accepted = accepted;
    }

    @Override
    public void read(ByteBuf buf) {
        windowId = buf.readByte();
        actionId = buf.readShort();
        accepted = buf.readBoolean();
    }

    @Override
    public void write(ByteBuf buf) {
        buf.writeByte(windowId);
        buf.writeShort(actionId);
        buf.writeBoolean(accepted);
    }

    @Override
    public void handle(AbstractPacketHandler handler) throws Exception {
        handler.handle(this);
    }
}
