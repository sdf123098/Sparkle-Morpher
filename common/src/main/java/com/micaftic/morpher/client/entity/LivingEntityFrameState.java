package com.micaftic.morpher.client.entity;

import com.micaftic.morpher.client.core.HostEntityFrameState;
import com.micaftic.morpher.core.compat.immersivemelodies.ImmersiveMelodiesCompat;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

public class LivingEntityFrameState<T extends LivingEntity> extends HostEntityFrameState<T> {

    private final ImmersiveMelodiesCompat.ImmersiveMelodiesData imData;

    private ItemStack mainHandItem;

    private ItemStack offHandItem;

    private boolean fishing;

    private int processedSwingPulseSequence;

    /** Monotonic id of the physical swing currently being tracked (a click pulse or a held-swing wrap). */
    private long swingInstanceId;

    /** Swing instance whose replay already reached the {@code swing} slot; {@code -1} = nothing replayed yet. */
    private long claimedSwingInstanceId = -1L;

    /** A click pulse announced this swing; the following vanilla swing start belongs to the same instance. */
    private boolean swingPulseClaimsVanillaStart;

    public LivingEntityFrameState(T t) {
        super(t);
        this.imData = new ImmersiveMelodiesCompat.ImmersiveMelodiesData();
        this.mainHandItem = ItemStack.EMPTY;
        this.offHandItem = ItemStack.EMPTY;
        this.fishing = false;
        this.processedSwingPulseSequence = 0;
    }

    @Override
    public void reset() {
        this.mainHandItem = ItemStack.EMPTY;
        this.offHandItem = ItemStack.EMPTY;
        this.fishing = false;
        this.processedSwingPulseSequence = 0;
        this.swingInstanceId = 0L;
        this.claimedSwingInstanceId = -1L;
        this.swingPulseClaimsVanillaStart = false;
        super.reset();
    }

    @Override
    public void onTimeUpdate(float currentTick, float deltaTick, float partialTick) {
        super.onTimeUpdate(currentTick, deltaTick, partialTick);
        // 更新沉浸式奏乐数据
        ImmersiveMelodiesCompat.updateMelodyProgress(this.entity, this.imData);
    }

    public ItemStack getHandItemsForAnimation(InteractionHand interactionHand) {
        if (interactionHand == InteractionHand.MAIN_HAND) {
            return this.mainHandItem;
        }
        return this.offHandItem;
    }

    public void setHandItemsForAnimation(ItemStack itemStack, InteractionHand interactionHand) {
        if (interactionHand == InteractionHand.MAIN_HAND) {
            this.mainHandItem = itemStack;
        } else {
            this.offHandItem = itemStack;
        }
    }

    public boolean updateFishingForAnimation(boolean fishing) {
        boolean changed = this.fishing != fishing;
        this.fishing = fishing;
        return changed;
    }

    private float lastVanillaSwingProgress = -1.0f;
    private boolean lastVanillaSwinging;

    public boolean markSwingPulseProcessed(int sequence) {
        if (sequence <= 0 || this.processedSwingPulseSequence == sequence) {
            return false;
        }
        this.processedSwingPulseSequence = sequence;
        // A click always opens a new swing: the vanilla swing it starts must not open a second one.
        this.swingInstanceId++;
        this.swingPulseClaimsVanillaStart = true;
        return true;
    }

    /**
     * Claims the replay right for the current swing instance.
     *
     * <p>One physical swing fires several start signals (local click pulse, vanilla swing start, and for
     * held attacks one per vanilla wrap). Replaying the {@code swing} slot more than once per swing makes
     * the authored {@code timeline@0} command ({@code v.swing_sword=1}) fire twice, which walks the model
     * attack chain two stages inside one swing. Every start signal opens at most one instance, and this
     * method returns {@code true} exactly once per instance.
     */
    public boolean claimSwingReplay() {
        if (this.swingInstanceId == this.claimedSwingInstanceId) {
            return false;
        }
        this.claimedSwingInstanceId = this.swingInstanceId;
        return true;
    }

    public boolean consumeVanillaSwingRestart(boolean vanillaSwinging, float vanillaSwingProgress, boolean suppressInitialStart) {
        if (!vanillaSwinging) {
            this.lastVanillaSwinging = false;
            this.lastVanillaSwingProgress = -1.0f;
            return false;
        }
        float clamped = Float.isFinite(vanillaSwingProgress)
                ? Math.max(0.0f, Math.min(1.0f, vanillaSwingProgress))
                : 0.0f;
        boolean started = !this.lastVanillaSwinging;
        boolean claimedByPulse = started && this.swingPulseClaimsVanillaStart;
        boolean wrapped = this.lastVanillaSwinging
                && this.lastVanillaSwingProgress >= 0.0f
                && clamped + 0.25f < this.lastVanillaSwingProgress;
        this.lastVanillaSwinging = true;
        this.lastVanillaSwingProgress = clamped;
        if (started) {
            this.swingPulseClaimsVanillaStart = false;
        }
        if (wrapped) {
            // Continuous mining/attacking: every vanilla wrap is a real new swing, local pulse or not.
            this.swingInstanceId++;
            return true;
        }
        if (started && !suppressInitialStart && !claimedByPulse) {
            this.swingInstanceId++;
            return true;
        }
        return false;
    }

    public void resetVanillaSwingTracking() {
        this.lastVanillaSwinging = false;
        this.lastVanillaSwingProgress = -1.0f;
    }

    public ImmersiveMelodiesCompat.ImmersiveMelodiesData getImmersiveMelodiesData() {
        return this.imData;
    }
}
