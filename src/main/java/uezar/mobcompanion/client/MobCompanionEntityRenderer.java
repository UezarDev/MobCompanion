package uezar.mobcompanion.client;

import net.minecraft.client.render.entity.EntityRendererFactory;
import net.minecraft.client.render.entity.MobEntityRenderer;
import net.minecraft.client.render.entity.model.EntityModelLayers;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.util.Identifier;
import uezar.mobcompanion.entity.MobCompanionEntity;

public class MobCompanionEntityRenderer extends MobEntityRenderer<MobCompanionEntity, PlayerEntityModel<MobCompanionEntity>> {
    private static final Identifier TEXTURE = Identifier.of("mobcompanion", "textures/entity/mob_companion.png");

    public MobCompanionEntityRenderer(EntityRendererFactory.Context context) {
        super(context, new PlayerEntityModel<>(context.getPart(EntityModelLayers.PLAYER), false), 0.6f);
    }

    @Override
    public Identifier getTexture(MobCompanionEntity entity) {
        return TEXTURE;
    }
}