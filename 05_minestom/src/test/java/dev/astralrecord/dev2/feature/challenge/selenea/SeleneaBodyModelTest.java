package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import java.util.List;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import org.junit.Test;

public class SeleneaBodyModelTest {
    @Test public void existingVisualUsesUnitScaleAndRetainsPoseAndTintContracts() {
        MinecraftServer.init();
        var model=new SeleneaBodyModel();
        var source=new Pos(2.5,65,3.5,135,20);
        var moving=model.update(SeleneaBodyModel.Pose.MOVE,5,1.25,false,false,false);
        var meta=(ItemDisplayMeta)moving.getEntityMeta();
        assertEquals(1,meta.getScale().x(),0);
        assertEquals("astralrecord:selenea",meta.getItemStack().get(DataComponents.ITEM_MODEL));
        var data=meta.getItemStack().get(DataComponents.CUSTOM_MODEL_DATA);
        assertEquals(List.of(2f),data.floats());
        assertEquals(135,model.spawn(source).position().yaw(),0);
        assertEquals(0,model.spawn(source).position().pitch(),0);
        model.update(SeleneaBodyModel.Pose.CAST,10,2.5,true,true,true);
        assertEquals(2,meta.getScale().x(),0);
        data=meta.getItemStack().get(DataComponents.CUSTOM_MODEL_DATA);
        assertEquals(List.of(3f),data.floats());
        assertEquals(List.of(TextColor.color(0xff6666)),data.colors());
        assertEquals(3,SeleneaBodyModel.Pose.ATTACK.bedrock);
        assertEquals(6,SeleneaBodyModel.Pose.RECOVERY.frame(9));
    }
}
