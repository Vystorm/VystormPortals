package at.esoren.vystormportals.travel;

import at.esoren.vystormportals.travel.internal.Diorama;
import at.esoren.vystormportals.travel.internal.RtpClasses;
import at.esoren.vystormportals.travel.internal.TravelGate;

import Vystorm.vystorm_core.visual.BlockPosition;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * The random teleport's preview (1.35.0): a frame lying on the floor gate's edges and, inside it, the destination's
 * surface as a small model of block displays with a post on the landing spot. Displays have no collision, are never
 * saved with the world (not persistent) and are removed with the gate. Spawned on the gate's region thread.
 */
final class GateModels {
    static final String TAG = "vystormportals.rtp-model";
    private final TravelGates runtime;

    GateModels(TravelGates runtime) { this.runtime = runtime; }

    /** Builds the model of a floor gate that has columns (any thread; the displays spawn on the gate's region). */
    void show(TravelGates.Gate gate) {
        TravelGate shape = gate.shape;
        World world = runtime.plugin.getServer().getWorld(shape.world());
        if (world == null || !shape.floor() || gate.columns.isEmpty()) return;
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, y = 0;
        for (BlockPosition cell : shape.blocks()) { minX = Math.min(minX, cell.x()); minZ = Math.min(minZ, cell.z()); y = cell.y() + 1; }
        Location corner = new Location(world, minX, y, minZ);
        RtpClasses.Settings rtp = runtime.random.settings;
        double width = shape.width();
        List<Diorama.Piece> pieces = new ArrayList<>(Diorama.frame(width, rtp.frameBlock()));
        pieces.addAll(Diorama.layout(gate.columns, rtp.area(), width, rtp.relief()));
        if (rtp.marker()) pieces.add(Diorama.marker(width, rtp.relief(), "minecraft:red_concrete"));
        runtime.regions().at(corner, () -> {
            if (!runtime.gates.containsValue(gate) || !world.isChunkLoaded(corner.getBlockX() >> 4, corner.getBlockZ() >> 4)) return;
            for (Diorama.Piece piece : pieces) {
                BlockData data = data(piece.block());
                if (data == null) continue;
                Location at = corner.clone().add(piece.x(), piece.y(), piece.z());
                BlockDisplay display = world.spawn(at, BlockDisplay.class, d -> {
                    d.setPersistent(false);
                    d.addScoreboardTag(TAG);
                    d.setBlock(data);
                    d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                            new Vector3f((float) piece.sx(), (float) piece.sy(), (float) piece.sz()), new AxisAngle4f()));
                });
                gate.model.add(display);
            }
            // closed while the displays were spawned: take them away again
            if (!runtime.gates.containsValue(gate)) remove(gate);
        });
    }

    /** Removes the model of a gate (each display on its own thread). */
    void remove(TravelGates.Gate gate) {
        List<Entity> old = List.copyOf(gate.model);
        gate.model.clear();
        for (Entity display : old) runtime.regions().with(display, display::remove);
    }

    /** The block of a piece, or null when the name is not a block this server knows (a misspelt frame block). */
    private BlockData data(String block) {
        try { return runtime.plugin.getServer().createBlockData(block); }
        catch (IllegalArgumentException unknown) {
            if (!block.equals("minecraft:polished_blackstone")) return data("minecraft:polished_blackstone");
            return null;
        }
    }
}
