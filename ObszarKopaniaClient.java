package pl.obszarkopania;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.command.CommandSource;
import net.minecraft.command.argument.IdentifierArgumentType;
import net.minecraft.registry.Registries;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.LinkedHashSet;
import java.util.Set;

/** Mod tylko kliencki: wszystkie wiadomosci widzisz tylko Ty. */
public class ObszarKopaniaClient implements ClientModInitializer {

    enum Mode { OFF, MANUAL, BOT }

    static BlockPos pos1, pos2;
    static Mode mode = Mode.OFF;
    static final Set<Identifier> allowed = new LinkedHashSet<>();
    static boolean nextIsPos2 = false;
    static BlockPos target;
    static int idleTicks = 0;
    static long lastDenyMsg = 0;
    static final double REACH = 4.0;

    static void resetBlocks() {
        allowed.clear();
        for (String s : new String[]{"stone", "cobblestone", "deepslate", "dirt", "andesite", "diorite", "granite"}) {
            allowed.add(Identifier.ofVanilla(s));
        }
    }

    @Override
    public void onInitializeClient() {
        resetBlocks();

        KeyBinding key = KeyBindingHelper.registerKeyBinding(
                new KeyBinding("key.obszarkopania.punkt", GLFW.GLFW_KEY_K, "key.categories.obszarkopania"));

        ClientCommandRegistrationCallback.EVENT.register((d, reg) -> registerCommands(d));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (key.wasPressed()) {
                if (nextIsPos2) setPoint(mc, 2); else setPoint(mc, 1);
            }
            botTick(mc);
        });

        // Tryb reczny: kopac mozna tylko w obszarze i tylko wybrane bloki
        AttackBlockCallback.EVENT.register((player, world, hand, pos, dir) -> {
            if (world.isClient && mode == Mode.MANUAL && hasArea()) {
                if (!canMine(world.getBlockState(pos), pos)) {
                    long now = System.currentTimeMillis();
                    if (now - lastDenyMsg > 1500) {
                        lastDenyMsg = now;
                        say(Text.literal("Tu nie mozesz kopac (poza obszarem lub blok niedozwolony).").formatted(Formatting.RED));
                    }
                    return ActionResult.FAIL;
                }
            }
            return ActionResult.PASS;
        });
    }

    // ---------- logika ----------

    static boolean hasArea() { return pos1 != null && pos2 != null; }

    static boolean inArea(BlockPos p) {
        return p.getX() >= Math.min(pos1.getX(), pos2.getX()) && p.getX() <= Math.max(pos1.getX(), pos2.getX())
            && p.getY() >= Math.min(pos1.getY(), pos2.getY()) && p.getY() <= Math.max(pos1.getY(), pos2.getY())
            && p.getZ() >= Math.min(pos1.getZ(), pos2.getZ()) && p.getZ() <= Math.max(pos1.getZ(), pos2.getZ());
    }

    static boolean canMine(BlockState st, BlockPos p) {
        return !st.isAir() && inArea(p) && allowed.contains(Registries.BLOCK.getId(st.getBlock()));
    }

    static void say(Text t) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.inGameHud != null) {
            mc.inGameHud.getChatHud().addMessage(Text.literal("[Obszar] ").formatted(Formatting.GOLD).append(t));
        }
    }

    static MutableText button(String label, String cmd, Formatting color) {
        return Text.literal("[" + label + "]").styled(s -> s
                .withColor(color).withBold(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, cmd)));
    }

    static void setPoint(MinecraftClient mc, int n) {
        if (mc.player == null) return;
        BlockPos p;
        if (mc.crosshairTarget != null && mc.crosshairTarget.getType() == HitResult.Type.BLOCK) {
            p = ((BlockHitResult) mc.crosshairTarget).getBlockPos();
        } else {
            p = mc.player.getBlockPos().down();
        }
        if (n == 1) { pos1 = p; nextIsPos2 = true; }
        else { pos2 = p; nextIsPos2 = false; }
        say(Text.literal("Punkt " + n + ": " + p.getX() + " " + p.getY() + " " + p.getZ()).formatted(Formatting.AQUA));
        if (hasArea()) areaReady();
    }

    static void areaReady() {
        int dx = Math.abs(pos1.getX() - pos2.getX()) + 1;
        int dy = Math.abs(pos1.getY() - pos2.getY()) + 1;
        int dz = Math.abs(pos1.getZ() - pos2.getZ()) + 1;
        say(Text.literal("Obszar gotowy: " + dx + "x" + dy + "x" + dz + ". Kto ma kopac?").formatted(Formatting.YELLOW));
        say(button("Bot kopie", "/obszar tryb bot", Formatting.GREEN)
                .append(Text.literal("  "))
                .append(button("Kopie sam", "/obszar tryb sam", Formatting.AQUA))
                .append(Text.literal("  "))
                .append(button("Bloki", "/obszar bloki lista", Formatting.GRAY)));
    }

    static BlockPos findTarget(MinecraftClient mc) {
        Vec3d eye = mc.player.getEyePos();
        int r = (int) Math.ceil(REACH);
        BlockPos c = BlockPos.ofFloored(eye);
        int x0 = Math.max(c.getX() - r, Math.min(pos1.getX(), pos2.getX()));
        int x1 = Math.min(c.getX() + r, Math.max(pos1.getX(), pos2.getX()));
        int y0 = Math.max(c.getY() - r, Math.min(pos1.getY(), pos2.getY()));
        int y1 = Math.min(c.getY() + r, Math.max(pos1.getY(), pos2.getY()));
        int z0 = Math.max(c.getZ() - r, Math.min(pos1.getZ(), pos2.getZ()));
        int z1 = Math.min(c.getZ() + r, Math.max(pos1.getZ(), pos2.getZ()));
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        BlockPos.Mutable m = new BlockPos.Mutable();
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) {
            m.set(x, y, z);
            if (!canMine(mc.world.getBlockState(m), m)) continue;
            double d = eye.squaredDistanceTo(Vec3d.ofCenter(m));
            if (d <= REACH * REACH && d < bestD) { bestD = d; best = m.toImmutable(); }
        }
        return best;
    }

    static void botTick(MinecraftClient mc) {
        if (mode != Mode.BOT || !hasArea() || mc.player == null || mc.world == null
                || mc.interactionManager == null || mc.currentScreen != null) return;

        if (target == null || !canMine(mc.world.getBlockState(target), target)) target = findTarget(mc);
        if (target == null) {
            if (++idleTicks == 60) {
                say(Text.literal("Brak blokow w zasiegu - podejdz blizej obszaru.").formatted(Formatting.GRAY));
            }
            return;
        }
        idleTicks = 0;

        Vec3d eye = mc.player.getEyePos();
        Vec3d c = Vec3d.ofCenter(target);
        double dx = c.x - eye.x, dy = c.y - eye.y, dz = c.z - eye.z;
        mc.player.setYaw((float) (MathHelper.atan2(dz, dx) * 180.0 / Math.PI) - 90.0f);
        mc.player.setPitch((float) -(MathHelper.atan2(dy, Math.sqrt(dx * dx + dz * dz)) * 180.0 / Math.PI));

        Direction face = Direction.getFacing(eye.x - c.x, eye.y - c.y, eye.z - c.z);
        mc.interactionManager.updateBlockBreakingProgress(target, face);
        mc.player.swingHand(Hand.MAIN_HAND);
    }

    // ---------- komendy ----------

    static int fb(CommandContext<FabricClientCommandSource> ctx, Text t) {
        ctx.getSource().sendFeedback(t);
        return 1;
    }

    static void registerCommands(CommandDispatcher<FabricClientCommandSource> d) {
        d.register(ClientCommandManager.literal("obszar")
            .then(ClientCommandManager.literal("pos1").executes(c -> { setPoint(MinecraftClient.getInstance(), 1); return 1; }))
            .then(ClientCommandManager.literal("pos2").executes(c -> { setPoint(MinecraftClient.getInstance(), 2); return 1; }))
            .then(ClientCommandManager.literal("tryb")
                .then(ClientCommandManager.literal("bot").executes(c -> {
                    if (!hasArea()) return fb(c, Text.literal("Najpierw zaznacz obszar (/obszar pos1, pos2 lub klawisz K).").formatted(Formatting.RED));
                    mode = Mode.BOT; target = null; idleTicks = 0;
                    return fb(c, Text.literal("Tryb BOT wlaczony. Bot kopie bloki w zasiegu reki - podchodz do obszaru. Stop: /obszar stop").formatted(Formatting.GREEN));
                }))
                .then(ClientCommandManager.literal("sam").executes(c -> {
                    if (!hasArea()) return fb(c, Text.literal("Najpierw zaznacz obszar.").formatted(Formatting.RED));
                    mode = Mode.MANUAL; target = null;
                    return fb(c, Text.literal("Tryb SAM: kopiesz tylko w obszarze i tylko wybrane bloki. Stop: /obszar stop").formatted(Formatting.AQUA));
                })))
            .then(ClientCommandManager.literal("stop").executes(c -> {
                mode = Mode.OFF; target = null;
                return fb(c, Text.literal("Zatrzymano.").formatted(Formatting.YELLOW));
            }))
            .then(ClientCommandManager.literal("wyczysc").executes(c -> {
                mode = Mode.OFF; pos1 = null; pos2 = null; target = null; nextIsPos2 = false;
                return fb(c, Text.literal("Obszar usuniety.").formatted(Formatting.YELLOW));
            }))
            .then(ClientCommandManager.literal("bloki")
                .then(ClientCommandManager.literal("lista").executes(c -> {
                    StringBuilder sb = new StringBuilder();
                    for (Identifier id : allowed) sb.append(id.getPath()).append(", ");
                    return fb(c, Text.literal("Dozwolone bloki: " + sb).formatted(Formatting.GRAY));
                }))
                .then(ClientCommandManager.literal("reset").executes(c -> {
                    resetBlocks();
                    return fb(c, Text.literal("Przywrocono domyslne bloki.").formatted(Formatting.YELLOW));
                }))
                .then(ClientCommandManager.literal("dodaj")
                    .then(ClientCommandManager.argument("blok", IdentifierArgumentType.identifier())
                        .suggests((x, b) -> CommandSource.suggestIdentifiers(Registries.BLOCK.getIds(), b))
                        .executes(c -> {
                            Identifier id = c.getArgument("blok", Identifier.class);
                            if (!Registries.BLOCK.containsId(id)) return fb(c, Text.literal("Nie ma takiego bloku.").formatted(Formatting.RED));
                            allowed.add(id);
                            return fb(c, Text.literal("Dodano: " + id.getPath()).formatted(Formatting.GREEN));
                        })))
                .then(ClientCommandManager.literal("usun")
                    .then(ClientCommandManager.argument("blok", IdentifierArgumentType.identifier())
                        .suggests((x, b) -> CommandSource.suggestIdentifiers(allowed, b))
                        .executes(c -> {
                            Identifier id = c.getArgument("blok", Identifier.class);
                            allowed.remove(id);
                            return fb(c, Text.literal("Usunieto: " + id.getPath()).formatted(Formatting.YELLOW));
                        })))));
    }
}
