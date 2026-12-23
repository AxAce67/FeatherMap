package sh.aki.feathermap.paper;

import com.destroystokyo.paper.event.block.BlockDestroyEvent;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFertilizeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.FluidLevelChangeEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.block.SpongeAbsorbEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.PortalCreateEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.event.world.WorldInitEvent;

/** Marks tiles stale when their blocks change, so they are made again the next time someone looks. */
final class Changes implements Listener {

    private final Tiles tiles;

    Changes(Tiles tiles) {
        this.tiles = tiles;
    }

    private void touch(Block b) {
        tiles.touch(b.getWorld(), b.getX(), b.getZ());
        int light = b.getBlockData().getLightEmission();
        if (light > 1) tiles.touchLight(b.getWorld(), b.getX(), b.getZ(), light - 1);
    }

    private void touch(List<Block> blocks) {
        for (Block b : blocks) touch(b);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(BlockPlaceEvent e) {
        touch(e.getBlock());
        if (e instanceof BlockMultiPlaceEvent m) states(m.getReplacedBlockStates()); // beds, doors
    }

    /** Water and lava from a bucket; what flows from there is reported by itself. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(PlayerBucketEmptyEvent e) {
        touch(e.getBlock());
        if (e.getBucket() == Material.LAVA_BUCKET) tiles.touchLight(e.getBlock().getWorld(), e.getBlock().getX(), e.getBlock().getZ(), 14);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(PlayerBucketFillEvent e) {
        touch(e.getBlock());
    }

    /** Flowing water and lava that dries up. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(FluidLevelChangeEvent e) {
        touch(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(SpongeAbsorbEvent e) {
        states(e.getBlocks());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(BlockFertilizeEvent e) {
        states(e.getBlocks());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(PortalCreateEvent e) {
        states(e.getBlocks());
    }

    /** Blocks that lose what they stood on: torches, flowers, the other half of a bed. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(BlockDestroyEvent e) {
        touch(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(BlockBreakEvent e) {
        touch(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(BlockBurnEvent e) {
        touch(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(BlockFadeEvent e) {
        touch(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(BlockFormEvent e) {
        touch(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(BlockSpreadEvent e) {
        touch(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(BlockGrowEvent e) {
        touch(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(LeavesDecayEvent e) {
        touch(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(BlockFromToEvent e) {
        touch(e.getToBlock());
        int light = e.getBlock().getBlockData().getLightEmission(); // lava
        if (light > 1) tiles.touchLight(e.getToBlock().getWorld(), e.getToBlock().getX(), e.getToBlock().getZ(), light - 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(EntityChangeBlockEvent e) {
        touch(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(BlockExplodeEvent e) {
        touch(e.getBlock());
        touch(e.blockList());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(EntityExplodeEvent e) {
        touch(e.blockList());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(BlockPistonExtendEvent e) {
        piston(e.getBlock(), e.getBlocks(), e.getDirection());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(BlockPistonRetractEvent e) {
        piston(e.getBlock(), e.getBlocks(), e.getDirection());
    }

    private void piston(Block piston, List<Block> moved, BlockFace dir) {
        touch(piston);
        for (Block b : moved) {
            touch(b);
            touch(b.getRelative(dir));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void on(StructureGrowEvent e) {
        states(e.getBlocks());
    }

    private void states(List<? extends BlockState> blocks) {
        for (BlockState s : blocks) tiles.touch(s.getWorld(), s.getX(), s.getZ());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    void on(ChunkLoadEvent e) {
        if (!e.isNewChunk()) return;
        // Both corners: one of them lies beside the next tile, whose edge changes too.
        int x = e.getChunk().getX() << 4, z = e.getChunk().getZ() << 4;
        tiles.touch(e.getWorld(), x, z);
        tiles.touch(e.getWorld(), x + 15, z + 15);
    }

    /** Before any of its chunks, so that a new world under an old name does not keep the old one's tiles. */
    @EventHandler(priority = EventPriority.MONITOR)
    void on(WorldInitEvent e) {
        tiles.know(e.getWorld());
    }
}
