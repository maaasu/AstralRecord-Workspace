package dev.astralrecord.server.feature.life.fishing.gui;

import java.util.*;
import net.minestom.server.coordinate.*;
import net.minestom.server.entity.*;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.*;
import net.minestom.server.network.packet.server.play.data.VecDelta;

/** Paper FishingVisuals と既存Geyser FishingVisualEntity の v1 wire契約。実変換確認は別。 */
final class FishingGeyserMarkers {
    static final long SPAWN=0x4153544649534831L,UPDATE=0x4153464000000000L;
    record Pose(int shift,long bits) {}
    private FishingGeyserMarkers() {}
    static SpawnEntityPacket marker(int id,UUID uuid,Pos origin) {
        return new SpawnEntityPacket(id,uuid,EntityType.TEXT_DISPLAY,origin,0,0,Vec.ZERO);
    }
    static List<ServerPacket> spawn(int id,int style,Pos origin) {
        return List.of(marker(id,new UUID(SPAWN,Integer.toUnsignedLong(id)|((long)style<<32)),origin),
                new EntityMetaDataPacket(id,Map.of(MetadataDef.HAS_NO_GRAVITY.index(),Metadata.Boolean(true))));
    }
    static List<ServerPacket> pose(int target,Pose pose,Pos origin) {
        int id=Entity.generateId();
        return List.of(marker(id,new UUID(UPDATE|((long)pose.shift()<<32)|Integer.toUnsignedLong(target),pose.bits()),origin),new DestroyEntitiesPacket(id));
    }
    static Pose encode(Pos tip,Pos hook,double sag) {
        double x=hook.x()-tip.x(),y=hook.y()-tip.y(),z=hook.z()-tip.z();
        double largest=Math.max(Math.abs(x),Math.max(Math.abs(y),Math.abs(z)));int shift=0;
        while(shift<19 && Math.round(Math.scalb(largest*256,-shift))>Short.MAX_VALUE)shift++;
        double units=Math.scalb(256,-shift);
        return new Pose(shift,axis(x*units)|(axis(y*units)<<16)|(axis(z*units)<<32)|(Math.round(Math.clamp(sag,0,1)*256)<<48));
    }
    private static long axis(double units){return Math.clamp(Math.round(units),Short.MIN_VALUE,Short.MAX_VALUE)&0xffffL;}
    static Pos quantized(Pos tip) {return new Pos(coordinate(tip.x()),coordinate(tip.y()),coordinate(tip.z()));}
    private static float coordinate(double value){return (float)(Math.round(value*4096)/4096d);}
    static long[] delta(Pos from,Pos to){return new long[]{Math.round((to.x()-from.x())*4096),Math.round((to.y()-from.y())*4096),Math.round((to.z()-from.z())*4096)};}
    static boolean fits(long[] values){for(long value:values)if(value<Short.MIN_VALUE || value>Short.MAX_VALUE)return false;return true;}
    static EntityPositionPacket movement(int id,long[] delta){return new EntityPositionPacket(id,new VecDelta.Linear((short)delta[0],(short)delta[1],(short)delta[2]),false);}
}
