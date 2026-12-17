package com.client69;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.Entity;
import net.minecraft.entity.decoration.ItemFrameEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.passive.TraderLlamaEntity;
import net.minecraft.entity.passive.WanderingTraderEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.*;
import net.minecraft.network.packet.c2s.play.SelectMerchantTradeC2SPacket;
import net.minecraft.registry.Registries;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.MerchantScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.state.property.Properties;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Path;
import java.util.*;
import java.util.function.Predicate;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

public class Client69 implements ClientModInitializer {
    static final List<Module> modules = new ArrayList<>();
    private boolean held;

    @Override
    public void onInitializeClient() {
        List<Module> finders = Finders.all();
        modules.addAll(finders);
        modules.addAll(Automation.all());
        modules.addAll(Utility.all(finders));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            boolean down = mc.currentScreen == null
                    && InputUtil.isKeyPressed(mc.getWindow(), GLFW.GLFW_KEY_RIGHT_SHIFT);
            if (down && !held && mc.player != null) mc.setScreen(new Menu());
            held = down;
            boolean inWorld = mc.player != null && mc.world != null;
            for (Module m : modules)
                if (m.on && (inWorld || m.runsWithoutWorld())) m.tick(mc);
        });

        HudElementRegistry.addLast(Identifier.of("client69", "hud"), (ctx, counter) -> {
            MinecraftClient mc = MinecraftClient.getInstance();
            int y = 6;
            for (Module m : modules)
                if (m.on) {
                    ctx.drawTextWithShadow(mc.textRenderer, m.name, 6, y, 0xFFFF55FF);
                    y += 10;
                    m.hud(mc, ctx);
                }
        });

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) ->
            dispatcher.register(literal("c69").then(argument("args", StringArgumentType.greedyString())
                .executes(ctx -> {
                    run(MinecraftClient.getInstance(), StringArgumentType.getString(ctx, "args"));
                    return 1;
                }))));
    }

    private void run(MinecraftClient mc, String line) {
        String[] a = line.trim().split(" ", 2);
        String value = a.length > 1 ? a[1] : "";
        try {
            switch (a[0]) {
                case "pos1" -> Automation.pos1 = mc.player.getBlockPos();
                case "pos2" -> Automation.pos2 = mc.player.getBlockPos();
                case "sell" -> Automation.sellItem = value;
                case "trade" -> Automation.tradeItem = value;
                case "staff" -> Utility.staff.add(value.toLowerCase());
                case "load" -> Module.msg(mc, "Loaded " + Automation.loadSchematic(
                        mc.runDirectory.toPath().resolve("schematics").resolve(value),
                        mc.player.getBlockPos()) + " blocks");
                default -> { Module.msg(mc, "pos1, pos2, sell, trade, staff, load"); return; }
            }
            Module.msg(mc, "OK: " + line);
        } catch (Exception e) {
            Module.msg(mc, "§cError: " + e.getMessage());
        }
    }
}

// ===================== BASE CLASSES =====================

abstract class Module {
    final String name;
    boolean on;
    protected int timer;

    protected Module(String name) { this.name = name; }

    void enable(MinecraftClient mc) {}
    void disable(MinecraftClient mc) {}
    void tick(MinecraftClient mc) {}
    void hud(MinecraftClient mc, DrawContext ctx) {}
    boolean runsWithoutWorld() { return false; }

    void set(MinecraftClient mc, boolean value) {
        if (on == value) return;
        on = value;
        timer = 0;
        if (value) enable(mc); else disable(mc);
        msg(mc, name + (value ? " §aON" : " §cOFF"));
    }

    static void msg(MinecraftClient mc, String s) {
        if (mc.player != null) mc.player.sendMessage(Text.literal("§d[69] §f" + s), false);
    }
}

class Util {
    static final double REACH = 4.5;

    static List<WorldChunk> chunks(MinecraftClient mc, int radius) {
        List<WorldChunk> out = new ArrayList<>();
        int cx = mc.player.getChunkPos().x, cz = mc.player.getChunkPos().z;
        for (int x = cx - radius; x <= cx + radius; x++)
            for (int z = cz - radius; z <= cz + radius; z++) {
                WorldChunk c = mc.world.getChunkManager().getWorldChunk(x, z);
                if (c != null) out.add(c);
            }
        return out;
    }

    static boolean inReach(MinecraftClient mc, BlockPos pos) {
        return mc.player.getEyePos().squaredDistanceTo(Vec3d.ofCenter(pos)) <= REACH * REACH;
    }

    static BlockPos nearest(MinecraftClient mc, Predicate<BlockPos> test) {
        BlockPos eye = BlockPos.ofFloored(mc.player.getEyePos()), best = null;
        double bestDist = REACH * REACH;
        for (BlockPos p : BlockPos.iterate(eye.add(-5, -5, -5), eye.add(5, 5, 5))) {
            double d = mc.player.getEyePos().squaredDistanceTo(Vec3d.ofCenter(p));
            if (d <= bestDist && test.test(p)) { best = p.toImmutable(); bestDist = d; }
        }
        return best;
    }

    static boolean breakable(MinecraftClient mc, BlockPos p) {
        BlockState s = mc.world.getBlockState(p);
        return !s.isAir() && s.getFluidState().isEmpty() && s.getHardness(mc.world, p) >= 0;
    }

    static void mine(MinecraftClient mc, BlockPos p) {
        mc.interactionManager.updateBlockBreakingProgress(p, Direction.UP);
        mc.player.swingHand(Hand.MAIN_HAND);
    }

    static boolean select(MinecraftClient mc, Predicate<ItemStack> test) {
        for (int i = 0; i < 9; i++)
            if (test.test(mc.player.getInventory().getStack(i))) {
                mc.player.getInventory().setSelectedSlot(i);
                return true;
            }
        return false;
    }

    static boolean place(MinecraftClient mc, BlockPos target) {
        for (Direction d : Direction.values()) {
            BlockPos support = target.offset(d);
            if (mc.world.getBlockState(support).isReplaceable()) continue;
            Direction face = d.getOpposite();
            Vec3d hit = Vec3d.ofCenter(support).add(face.getOffsetX() * 0.5,
                    face.getOffsetY() * 0.5, face.getOffsetZ() * 0.5);
            mc.interactionManager.interactBlock(mc.player, Hand.MAIN_HAND,
                    new BlockHitResult(hit, face, support, false));
            return true;
        }
        return false;
    }

    static void click(MinecraftClient mc, int slot, int button, SlotActionType type) {
        mc.interactionManager.clickSlot(mc.player.currentScreenHandler.syncId,
                slot, button, type, mc.player);
    }

    static void command(MinecraftClient mc, String cmd) {
        mc.player.networkHandler.sendChatCommand(cmd);
    }
}

// ===================== BASE FINDING =====================

class Finders {
    static int count(WorldChunk c, int maxY, Predicate<BlockState> test) {
        int n = 0;
        ChunkSection[] sections = c.getSectionArray();
        for (int i = 0; i < sections.length; i++) {
            if (c.sectionIndexToCoord(i) * 16 >= maxY || sections[i].isEmpty()) continue;
            for (int x = 0; x < 16; x++)
                for (int y = 0; y < 16; y++)
                    for (int z = 0; z < 16; z++)
                        if (test.test(sections[i].getBlockState(x, y, z))) n++;
        }
        return n;
    }

    static int storageScore(WorldChunk c) {
        int score = 0;
        for (BlockEntity be : c.getBlockEntities().values()) {
            if (be instanceof ShulkerBoxBlockEntity || be instanceof MobSpawnerBlockEntity) score += 10;
            else if (be.getPos().getY() >= 0) continue;
            else if (be instanceof HopperBlockEntity || be instanceof AbstractFurnaceBlockEntity) score += 3;
            else if (be instanceof ChestBlockEntity || be instanceof BarrelBlockEntity) score += 2;
        }
        return score;
    }

    static int rotatedDeepslate(WorldChunk c) {
        return count(c, 0, s -> s.isOf(Blocks.DEEPSLATE) && s.get(Properties.AXIS) != Direction.Axis.Y);
    }

    static int builtBlocks(WorldChunk c) {
        return count(c, 0, s -> s.isOf(Blocks.OBSIDIAN) || s.isOf(Blocks.CRAFTING_TABLE)
                || s.isOf(Blocks.TORCH) || s.isOf(Blocks.WALL_TORCH) || s.isOf(Blocks.LADDER));
    }

    static class ChunkScanner extends Module {
        interface Scorer { int score(WorldChunk c); }
        final Scorer scorer;
        final int threshold;
        final boolean map;
        final Set<Long> seen = new HashSet<>();
        final Map<Long, Integer> hits = new HashMap<>();
        private Object world;

        ChunkScanner(String name, int threshold, boolean map, Scorer scorer) {
            super(name);
            this.threshold = threshold;
            this.map = map;
            this.scorer = scorer;
        }

        @Override void enable(MinecraftClient mc) { seen.clear(); hits.clear(); }

        @Override void tick(MinecraftClient mc) {
            if (world != mc.world) { world = mc.world; enable(mc); }
            if (timer++ % 40 != 0) return;
            int budget = 24;
            for (WorldChunk c : Util.chunks(mc, 8)) {
                ChunkPos p = c.getPos();
                if (!seen.add(ChunkPos.toLong(p.x, p.z))) continue;
                int score = scorer.score(c);
                if (score >= threshold) {
                    hits.put(ChunkPos.toLong(p.x, p.z), score);
                    msg(mc, name + ": X " + (p.x * 16 + 8) + " Z " + (p.z * 16 + 8) + " score " + score);
                }
                if (--budget == 0) break;
            }
        }

        @Override void hud(MinecraftClient mc, DrawContext ctx) {
            if (!map || mc.player == null) return;
            int size = 4, r = 10, ox = ctx.getScaledWindowWidth() - (r * 2 + 1) * size - 6, oy = 6;
            ctx.fill(ox, oy, ox + (r * 2 + 1) * size, oy + (r * 2 + 1) * size, 0x90000000);
            ChunkPos me = mc.player.getChunkPos();
            for (long key : hits.keySet()) {
                int dx = ChunkPos.getPackedX(key) - me.x, dz = ChunkPos.getPackedZ(key) - me.z;
                if (Math.abs(dx) > r || Math.abs(dz) > r) continue;
                int x = ox + (dx + r) * size, y = oy + (dz + r) * size;
                ctx.fill(x, y, x + size, y + size, 0xFFFF4040);
            }
            ctx.fill(ox + r * size, oy + r * size, ox + (r + 1) * size, oy + (r + 1) * size, 0xFF40FF40);
        }
    }

    static class EntityAlert extends Module {
        final Predicate<Entity> test;
        final Set<UUID> seen = new HashSet<>();

        EntityAlert(String name, Predicate<Entity> test) { super(name); this.test = test; }

        @Override void enable(MinecraftClient mc) { seen.clear(); }

        @Override void tick(MinecraftClient mc) {
            if (timer++ % 10 != 0) return;
            for (Entity e : mc.world.getEntities())
                if (e != mc.player && test.test(e) && seen.add(e.getUuid()))
                    msg(mc, name + ": " + e.getName().getString() + " at " + e.getBlockPos().toShortString());
        }
    }

    static class NetheriteFinder extends Module {
        final Set<BlockPos> seen = new HashSet<>();
        private int cursor;
        NetheriteFinder() { super("Netherite Finder"); }

        @Override void enable(MinecraftClient mc) { seen.clear(); cursor = 0; }

        @Override void tick(MinecraftClient mc) {
            if (timer++ % 4 != 0) return;
            List<WorldChunk> chunks = Util.chunks(mc, 4);
            if (chunks.isEmpty()) return;
            WorldChunk c = chunks.get(cursor++ % chunks.size());
            BlockPos start = new BlockPos(c.getPos().getStartX(), 8, c.getPos().getStartZ());
            for (BlockPos p : BlockPos.iterate(start, start.add(15, 112, 15)))
                if (c.getBlockState(p).isOf(Blocks.ANCIENT_DEBRIS) && seen.add(p.toImmutable()))
                    msg(mc, "Ancient debris at " + p.toShortString());
        }
    }

    static List<Module> all() {
        return List.of(
            new ChunkScanner("Chunk Finder", 6, false, Finders::storageScore),
            new ChunkScanner("Chunk Finder V2", 14, false,
                    c -> storageScore(c) + builtBlocks(c)),
            new ChunkScanner("Sus Chunk Finder", 4, false, Finders::rotatedDeepslate),
            new ChunkScanner("Sus Chunk Finder V2", 12, true,
                    c -> storageScore(c) + rotatedDeepslate(c) + builtBlocks(c)),
            new NetheriteFinder(),
            new EntityAlert("Deep Player Finder", e -> e instanceof PlayerEntity && e.getY() < 0),
            new EntityAlert("Trader Finder",
                    e -> e instanceof WanderingTraderEntity || e instanceof TraderLlamaEntity),
            new EntityAlert("Elytra Finder",
                    e -> e instanceof ItemFrameEntity f && f.getHeldItemStack().isOf(Items.ELYTRA))
        );
    }
}

// ===================== AUTOMATION =====================

class Automation {
    static BlockPos pos1, pos2;
    static String sellItem = "minecraft:bone", tradeItem = "minecraft:emerald";
    static final Map<BlockPos, Block> schematic = new LinkedHashMap<>();

    static int loadSchematic(Path file, BlockPos origin) throws Exception {
        NbtCompound root = NbtIo.readCompressed(file, NbtSizeTracker.ofUnlimitedBytes());
        NbtList palette = root.getListOrEmpty("palette");
        List<NbtElement> blocks = new ArrayList<>();
        root.getListOrEmpty("blocks").forEach(blocks::add);
        blocks.sort(Comparator.comparingInt(e ->
                ((NbtCompound) e).getListOrEmpty("pos").getInt(1, 0)));
        schematic.clear();
        for (NbtElement e : blocks) {
            NbtCompound b = (NbtCompound) e;
            NbtList p = b.getListOrEmpty("pos");
            String id = palette.getCompoundOrEmpty(b.getInt("state", 0)).getString("Name", "minecraft:air");
            Block block = Registries.BLOCK.get(Identifier.of(id));
            if (block != Blocks.AIR)
                schematic.put(origin.add(p.getInt(0, 0), p.getInt(1, 0), p.getInt(2, 0)), block);
        }
        return schematic.size();
    }

    static class AutoBuilder extends Module {
        AutoBuilder() { super("Auto Builder"); }
        @Override void tick(MinecraftClient mc) {
            if (mc.currentScreen != null || timer++ % 5 != 0) return;
            for (var e : schematic.entrySet()) {
                BlockPos p = e.getKey();
                if (!Util.inReach(mc, p) || !mc.world.getBlockState(p).isReplaceable()) continue;
                if (!Util.select(mc, s -> s.getItem() instanceof BlockItem b && b.getBlock() == e.getValue())) continue;
                if (Util.place(mc, p)) return;
            }
        }
    }

    static class AreaMiner extends Module {
        AreaMiner() { super("Auto Area Miner"); }
        @Override void tick(MinecraftClient mc) {
            if (pos1 == null || pos2 == null) {
                msg(mc, "Set /c69 pos1 and /c69 pos2 first");
                set(mc, false);
                return;
            }
            int x1 = Math.min(pos1.getX(), pos2.getX()), x2 = Math.max(pos1.getX(), pos2.getX());
            int y1 = Math.min(pos1.getY(), pos2.getY()), y2 = Math.max(pos1.getY(), pos2.getY());
            int z1 = Math.min(pos1.getZ(), pos2.getZ()), z2 = Math.max(pos1.getZ(), pos2.getZ());
            BlockPos t = Util.nearest(mc, p -> p.getX() >= x1 && p.getX() <= x2 && p.getY() >= y1
                    && p.getY() <= y2 && p.getZ() >= z1 && p.getZ() <= z2 && Util.breakable(mc, p));
            if (t != null) Util.mine(mc, t);
        }
    }

    static class OreMiner extends Module {
        OreMiner() { super("Auto Ore Miner"); }
        @Override void tick(MinecraftClient mc) {
            BlockPos t = Util.nearest(mc, p -> {
                var s = mc.world.getBlockState(p);
                return s.isIn(BlockTags.DIAMOND_ORES) || s.isIn(BlockTags.IRON_ORES)
                        || s.isIn(BlockTags.GOLD_ORES) || s.isOf(Blocks.ANCIENT_DEBRIS);
            });
            if (t != null) Util.mine(mc, t);
        }
    }

    static class TreeFarmer extends Module {
        TreeFarmer() { super("Tree Farmer"); }
        @Override void tick(MinecraftClient mc) {
            BlockPos log = Util.nearest(mc, p -> mc.world.getBlockState(p).isIn(BlockTags.LOGS));
            if (log != null) { Util.mine(mc, log); return; }
            if (timer++ % 10 != 0) return;
            BlockPos spot = Util.nearest(mc, p -> mc.world.getBlockState(p).isAir()
                    && mc.world.getBlockState(p.down()).isIn(BlockTags.DIRT));
            if (spot != null && Util.select(mc, s -> s.isIn(ItemTags.SAPLINGS))) Util.place(mc, spot);
        }
    }

    static class TunnelMiner extends Module {
        TunnelMiner() { super("AutoMine"); }
        @Override void tick(MinecraftClient mc) {
            Direction d = mc.player.getHorizontalFacing();
            BlockPos feet = mc.player.getBlockPos(), ahead = feet.offset(d);
            for (BlockPos p : BlockPos.iterate(ahead.down(), ahead.offset(d, 2).up(2)))
                if (mc.world.getBlockState(p).getFluidState().isIn(FluidTags.LAVA)) {
                    msg(mc, "§cLava ahead");
                    set(mc, false);
                    return;
                }
            if (mc.world.getBlockState(ahead.down()).isReplaceable()) {
                msg(mc, "§cDrop ahead");
                set(mc, false);
                return;
            }
            BlockPos t = Util.breakable(mc, ahead.up()) ? ahead.up() : Util.breakable(mc, ahead) ? ahead : null;
            mc.options.forwardKey.setPressed(t == null);
            if (t != null) Util.mine(mc, t);
        }
        @Override void disable(MinecraftClient mc) { mc.options.forwardKey.setPressed(false); }
    }

    static class BoneDropper extends Module {
        BoneDropper() { super("Bone Dropper"); }
        @Override void tick(MinecraftClient mc) {
            if (mc.currentScreen != null || timer++ % 4 != 0) return;
            for (int i = 0; i < 36; i++)
                if (mc.player.getInventory().getStack(i).isOf(Items.BONE)) {
                    Util.click(mc, i < 9 ? i + 36 : i, 1, SlotActionType.THROW);
                    return;
                }
        }
    }

    static class VillagerTrade extends Module {
        VillagerTrade() { super("Auto Villager Trade"); }
        @Override void tick(MinecraftClient mc) {
            if (timer++ % 6 != 0 || !(mc.player.currentScreenHandler instanceof MerchantScreenHandler h)) return;
            var offers = h.getRecipes();
            for (int i = 0; i < offers.size(); i++) {
                var o = offers.get(i);
                String id = Registries.ITEM.getId(o.getSellItem().getItem()).toString();
                if (o.isDisabled() || !id.equals(tradeItem)) continue;
                h.setRecipeIndex(i);
                h.switchTo(i);
                mc.player.networkHandler.sendPacket(new SelectMerchantTradeC2SPacket(i));
                Util.click(mc, 2, 0, SlotActionType.QUICK_MOVE);
                return;
            }
        }
    }

    static class AutoSell extends Module {
        private boolean opened;
        AutoSell() { super("AutoSell"); }
        @Override void enable(MinecraftClient mc) { opened = false; }
        @Override void tick(MinecraftClient mc) {
            timer++;
            if (!(mc.player.currentScreenHandler instanceof GenericContainerScreenHandler h)) {
                if (timer % 100 == 1 && has(mc)) { Util.command(mc, "sell"); opened = true; }
                return;
            }
            if (!opened || timer % 4 != 0) return;
            for (Slot s : h.slots)
                if (s.inventory == mc.player.getInventory() && matches(s)) {
                    Util.click(mc, s.id, 0, SlotActionType.QUICK_MOVE);
                    return;
                }
            mc.player.closeHandledScreen();
            opened = false;
        }
        private boolean matches(Slot s) {
            return Registries.ITEM.getId(s.getStack().getItem()).toString().equals(sellItem);
        }
        private boolean has(MinecraftClient mc) {
            return mc.player.playerScreenHandler.slots.stream().anyMatch(this::matches);
        }
    }

    static class SellChest extends Module {
        final Module sell;
        SellChest(Module sell) { super("Auto Sell Chest"); this.sell = sell; }
        @Override void tick(MinecraftClient mc) {
            if (sell.on || timer++ % 4 != 0
                    || !(mc.player.currentScreenHandler instanceof GenericContainerScreenHandler h)) return;
            for (Slot s : h.slots)
                if (s.inventory != mc.player.getInventory() && s.hasStack()
                        && Registries.ITEM.getId(s.getStack().getItem()).toString().equals(sellItem)
                        && mc.player.getInventory().getEmptySlot() >= 0) {
                    Util.click(mc, s.id, 0, SlotActionType.QUICK_MOVE);
                    return;
                }
            mc.player.closeHandledScreen();
            sell.set(mc, true);
        }
    }

    static List<Module> all() {
        AutoSell sell = new AutoSell();
        return List.of(new AutoBuilder(), new AreaMiner(), new OreMiner(), new TreeFarmer(),
                new TunnelMiner(), new BoneDropper(), new VillagerTrade(), sell, new SellChest(sell));
    }
}

// ===================== UTILITY =====================

class Utility {
    static final Set<String> staff = new HashSet<>();

    static boolean playerNear(MinecraftClient mc) {
        return mc.world.getPlayers().stream().anyMatch(p -> p != mc.player);
    }

    static class RegionMap extends Module {
        RegionMap() { super("RegionMap"); }
        @Override void hud(MinecraftClient mc, DrawContext ctx) {
            if (mc.player == null) return;
            int rx = Math.floorDiv(mc.player.getBlockX(), 512), rz = Math.floorDiv(mc.player.getBlockZ(), 512);
            ctx.drawTextWithShadow(mc.textRenderer, "Region file " + rx + ", " + rz, 6, 90, 0xFFFFFFFF);
            int ox = 6, oy = 102, size = 48;
            ctx.fill(ox, oy, ox + size, oy + size, 0x90000000);
            int px = ox + Math.floorMod(mc.player.getBlockX(), 512) * size / 512;
            int pz = oy + Math.floorMod(mc.player.getBlockZ(), 512) * size / 512;
            ctx.fill(px - 1, pz - 1, px + 2, pz + 2, 0xFF40FF40);
        }
    }

    static class StaffList extends Module {
        StaffList() { super("Staff List"); }
        @Override void hud(MinecraftClient mc, DrawContext ctx) {
            if (mc.getNetworkHandler() == null) return;
            int y = 160;
            ctx.drawTextWithShadow(mc.textRenderer, "Staff online:", 6, y, 0xFFFF55FF);
            for (PlayerListEntry e : mc.getNetworkHandler().getPlayerList()) {
                String n = e.getProfile().name();
                if (staff.contains(n.toLowerCase()))
                    ctx.drawTextWithShadow(mc.textRenderer, n, 6, y += 10, 0xFFFF5555);
            }
        }
    }

    static class RtpBaseAlert extends Module {
        private final List<Module> finders;
        RtpBaseAlert(List<Module> finders) { super("RTP Base Alert"); this.finders = finders; }
        @Override void tick(MinecraftClient mc) {
            if (playerNear(mc)) { msg(mc, "§cPlayer found, stopping"); set(mc, false); return; }
            for (Module m : finders)
                if (m instanceof Finders.ChunkScanner s && s.on && !s.hits.isEmpty()) {
                    msg(mc, "§aPossible base found, stopping");
                    set(mc, false);
                    return;
                }
            if (timer++ % 600 == 0) Util.command(mc, "rtp");
        }
    }

    static class SilentHome extends Module {
        SilentHome() { super("Silent Home"); }
        @Override void tick(MinecraftClient mc) {
            switch (timer++) {
                case 0 -> Util.command(mc, "sethome 1");
                case 40 -> Util.command(mc, "rtp");
                case 300 -> Util.command(mc, "home 1");
                case 301 -> set(mc, false);
                default -> {}
            }
        }
    }

    static class Relog extends Module {
        private ServerInfo server;
        Relog() { super("Relog"); }
        @Override boolean runsWithoutWorld() { return true; }
        @Override void enable(MinecraftClient mc) {
            server = mc.getCurrentServerEntry();
            if (server == null || mc.getNetworkHandler() == null) { on = false; return; }
            mc.getNetworkHandler().getConnection().disconnect(Text.literal("Relogging"));
        }
        @Override void tick(MinecraftClient mc) {
            if (timer++ < 60) return;
            on = false;
            ConnectScreen.connect(new TitleScreen(), mc, ServerAddress.parse(server.address), server, false, null);
        }
    }

    static class SpawnerProtect extends Module {
        SpawnerProtect() { super("SpawnerProtect"); }
        @Override void tick(MinecraftClient mc) {
            if (timer == 0 && !playerNear(mc)) return;
            timer++;
            BlockPos s = Util.nearest(mc, p -> mc.world.getBlockState(p).isOf(Blocks.SPAWNER));
            if (s != null && timer < 200) {
                mc.options.sneakKey.setPressed(true);
                Util.select(mc, i -> i.getItem().toString().endsWith("_pickaxe"));
                Util.mine(mc, s);
                return;
            }
            mc.options.sneakKey.setPressed(false);
            set(mc, false);
            mc.getNetworkHandler().getConnection().disconnect(Text.literal("SpawnerProtect: player nearby"));
        }
    }

    static class AutoTotem extends Module {
        AutoTotem() { super("Auto Totem"); }
        @Override void tick(MinecraftClient mc) {
            if (mc.currentScreen != null || mc.player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) return;
            for (int i = 0; i < 36; i++)
                if (mc.player.getInventory().getStack(i).isOf(Items.TOTEM_OF_UNDYING)) {
                    Util.click(mc, i < 9 ? i + 36 : i, 40, SlotActionType.SWAP);
                    return;
                }
        }
    }

    static class Fullbright extends Module {
        Fullbright() { super("Fullbright"); }
        @Override void tick(MinecraftClient mc) {
            mc.player.addStatusEffect(new StatusEffectInstance(StatusEffects.NIGHT_VISION, 400, 0, false, false));
        }
        @Override void disable(MinecraftClient mc) {
            if (mc.player != null) mc.player.removeStatusEffect(StatusEffects.NIGHT_VISION);
        }
    }

    static class AutoWalk extends Module {
        AutoWalk() { super("Auto Walk"); }
        @Override void tick(MinecraftClient mc) { mc.options.forwardKey.setPressed(true); }
        @Override void disable(MinecraftClient mc) { mc.options.forwardKey.setPressed(false); }
    }

    static List<Module> all(List<Module> finders) {
        return List.of(new RegionMap(), new StaffList(), new RtpBaseAlert(finders), new SilentHome(),
                new Relog(), new SpawnerProtect(), new AutoTotem(), new Fullbright(), new AutoWalk());
    }
}

// ===================== MENU =====================

class Menu extends Screen {
    Menu() { super(Text.literal("69 Client")); }

    @Override
    protected void init() {
        int cols = 3, w = Math.min(130, (width - 20) / cols), h = 18;
        int rows = (Client69.modules.size() + cols - 1) / cols;
        int left = (width - cols * w) / 2, top = Math.max(4, (height - rows * h) / 2);
        for (int i = 0; i < Client69.modules.size(); i++) {
            Module m = Client69.modules.get(i);
            addDrawableChild(ButtonWidget.builder(label(m), b -> {
                m.set(client, !m.on);
                b.setMessage(label(m));
            }).dimensions(left + (i % cols) * w, top + (i / cols) * h, w - 2, h - 2).build());
        }
    }

    private static Text label(Module m) {
        return Text.literal((m.on ? "§a" : "§7") + m.name);
    }

    @Override
    public boolean shouldPause() { return false; }
}
