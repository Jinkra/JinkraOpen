package cn.jinkra.open;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.Plugin;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * PlaceholderAPI 扩展：子服现在开没开、什么时候开，给大厅的 NPC 用。放在大厅 plugins/PlaceholderAPI/expansions，/papi register 即可生效，不用重启。
 *   %jinkraopen_creative_state%  “● 现在开放”或“● 暂未开放”：子服开着机，并且在定时开放的时间里（没设定时就只看开没开机）
 *   %jinkraopen_creative_time%   开放时间（北京时间），读部署器的 deploy/schedule.json
 * 设过 /npc metadata set jinkraopen creative 的 NPC，右键会送玩家过去；子服没开机时只提示开放时间。没到开放时间能不能进，由代理插件 JinkraGate 决定。
 * 这些 NPC 还会看 4 格内最近的人，人走了转回 /npc metadata set jinkrayaw 90 定的方向；手里的东西用 jinkraitem 设，胸甲位置用 jinkrachest 设，air 表示空着。
 * 不用 Citizens 自带的 /npc command：它把指令交给 NPC 实体的任务执行，在 Leaf 上不会跑。
 */
public final class OpenExpansion extends PlaceholderExpansion implements Listener, me.clip.placeholderapi.expansion.Taskable {
    private record Info(long at, boolean up, LocalDateTime from, LocalDateTime to) {
        boolean open(LocalDateTime now) { return up && (from == null || !now.isBefore(from) && now.isBefore(to)); }
    }
    private static final double LOOK = 4, SHOW = 32; // 看人的距离；多远以内有人才处理
    private static final DateTimeFormatter IN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"), DAY = DateTimeFormatter.ofPattern("M月d日 HH:mm"), CLOCK = DateTimeFormatter.ofPattern("HH:mm");
    private final Path root = Bukkit.getWorldContainer().toPath().toAbsolutePath().normalize().getParent().getParent();
    private final Map<String, Info> known = new ConcurrentHashMap<>();
    private final Map<String, Boolean> busy = new ConcurrentHashMap<>();
    private org.bukkit.scheduler.BukkitTask task;
    private final Map<java.util.UUID, Long> clicked = new ConcurrentHashMap<>();

    @Override public String getIdentifier() { return "jinkraopen"; }
    @Override public String getAuthor() { return "Jinkra"; }
    @Override public String getVersion() { return "1.0.0"; }
    @Override public boolean persist() { return true; }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true) public void onClick(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        String id = target(e.getRightClicked()); if (id != null) { e.setCancelled(true); go(e.getPlayer(), id, e.getRightClicked()); }
    }
    /** 从 IWMC 回来时，客户端不会自己撤掉它的材质包，大厅的方块会变样 */
    @EventHandler public void onJoin(PlayerJoinEvent e) { e.getPlayer().removeResourcePacks(); }
    /** 扩展看不到 Citizens 的类，只能反射 */
    private static Object call(String type, String method, Object on, Class<?>[] in, Object... args) throws ReflectiveOperationException {
        return Bukkit.getPluginManager().getPlugin("Citizens").getClass().getClassLoader().loadClass("net.citizensnpcs." + type).getMethod(method, in).invoke(on, args);
    }
    private static Object registry() throws ReflectiveOperationException { return call("api.CitizensAPI", "getNPCRegistry", null, new Class<?>[0]); }
    private static String meta(Object npc, String key) throws ReflectiveOperationException {
        Object v = call("api.npc.MetadataStore", "get", call("api.npc.NPC", "data", npc, new Class<?>[0]), new Class<?>[]{String.class}, key);
        return v == null ? null : v.toString();
    }
    private static String target(Entity n) {
        if (!n.hasMetadata("NPC") || Bukkit.getPluginManager().getPlugin("Citizens") == null) return null;
        try {
            Object npc = call("api.npc.NPCRegistry", "getNPC", registry(), new Class<?>[]{Entity.class}, n);
            return npc == null ? null : meta(npc, "jinkraopen");
        } catch (ReflectiveOperationException x) { Bukkit.getLogger().warning("[JinkraOpen] 读不到 NPC：" + x); return null; }
    }

    /** 每 4 刻看一次。转头交给 Citizens 的 RotationTrait，它会平滑地转 */
    private void act() {
        if (Bukkit.getOnlinePlayers().isEmpty() || !Bukkit.getPluginManager().isPluginEnabled("Citizens")) return;
        try {
            Class<?> rotation = Bukkit.getPluginManager().getPlugin("Citizens").getClass().getClassLoader().loadClass("net.citizensnpcs.trait.RotationTrait");
            for (Object npc : (Iterable<?>) registry()) {
                if (meta(npc, "jinkraopen") == null || !(call("api.npc.NPC", "getEntity", npc, new Class<?>[0]) instanceof Player body)) continue;
                Player near = null; double best = SHOW * SHOW;
                for (Player p : body.getWorld().getPlayers()) {
                    double d = p.getLocation().distanceSquared(body.getLocation());
                    if (d < best && p.getGameMode() != org.bukkit.GameMode.SPECTATOR && !p.hasMetadata("NPC")) { best = d; near = p; }
                }
                if (near == null) continue;
                String yaw = meta(npc, "jinkrayaw");
                if (yaw != null) {
                    Object turn = rotation.getMethod("getPhysicalSession").invoke(call("api.npc.NPC", "getOrAddTrait", npc, new Class<?>[]{Class.class}, rotation));
                    if (best <= LOOK * LOOK) turn.getClass().getMethod("rotateToFace", Entity.class).invoke(turn, near);
                    else turn.getClass().getMethod("rotateToHave", float.class, float.class).invoke(turn, Float.parseFloat(yaw), 0f);
                }
                wear(body, EquipmentSlot.HAND, meta(npc, "jinkraitem"));
                wear(body, EquipmentSlot.CHEST, meta(npc, "jinkrachest"));
            }
        } catch (ReflectiveOperationException | RuntimeException x) {
            Bukkit.getLogger().warning("[JinkraOpen] NPC 看人停用：" + x + (x.getCause() == null ? "" : "，" + x.getCause()));
            task.cancel();
        }
    }
    /** item 是物品英文名，air 表示空着，没设就不管 */
    private static void wear(Player body, EquipmentSlot slot, String item) {
        var m = item == null ? null : org.bukkit.Material.matchMaterial(item);
        if (m != null && body.getInventory().getItem(slot).getType() != m) body.getInventory().setItem(slot, new org.bukkit.inventory.ItemStack(m));
    }
    @Override public void start() { task = Bukkit.getScheduler().runTaskTimer(getPlaceholderAPI(), this::act, 20, 4); }
    @Override public void stop() { if (task != null) task.cancel(); }
    /** NPC 头顶的名字，带颜色 */
    private static net.kyori.adventure.text.Component name(Entity n, String id) {
        try {
            Object npc = call("api.npc.NPCRegistry", "getNPC", registry(), new Class<?>[]{Entity.class}, n);
            return net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().deserialize(call("api.npc.NPC", "getRawName", npc, new Class<?>[0]).toString());
        } catch (ReflectiveOperationException | RuntimeException x) { return net.kyori.adventure.text.Component.text(id); }
    }
    private void go(Player p, String id, Entity n) {
        long now = System.currentTimeMillis(); Long last = clicked.put(p.getUniqueId(), now);
        if (last != null && now - last < 1500) return;
        Info i = state(id);
        if (i == null || !i.up) { p.sendMessage(net.kyori.adventure.text.Component.empty().append(name(n, id)).append(net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacySection().deserialize("  §c● 暂未开放  " + (i == null ? "" : time(i, LocalDateTime.now(ZoneId.of("Asia/Shanghai"))))))); return; }
        Plugin papi = getPlaceholderAPI(); var b = new ByteArrayOutputStream(); var o = new DataOutputStream(b);
        try { o.writeUTF("Connect"); o.writeUTF(id); } catch (IOException x) { throw new IllegalStateException(x); }
        if (!Bukkit.getMessenger().isOutgoingChannelRegistered(papi, "BungeeCord")) Bukkit.getMessenger().registerOutgoingPluginChannel(papi, "BungeeCord");
        p.sendPluginMessage(papi, "BungeeCord", b.toByteArray());
    }
    /** 上次查到的状态，过了 3 秒就在后台重查。查端口可能要等，不能占用主线程 */
    private Info state(String id) {
        Info i = known.get(id);
        if ((i == null || System.currentTimeMillis() - i.at > 3000) && busy.putIfAbsent(id, true) == null) CompletableFuture.runAsync(() -> { try { known.put(id, look(id)); } finally { busy.remove(id); } });
        return i;
    }

    @Override public String onRequest(OfflinePlayer player, String params) {
        int cut = params.lastIndexOf('_'); if (cut < 1) return null;
        String id = params.substring(0, cut), what = params.substring(cut + 1);
        if (!id.matches("[a-z0-9-]+") || !Files.isDirectory(root.resolve("servers").resolve(id))) return null;
        Info i = state(id);
        if (i == null) return "";
        return switch (what) {
            case "state" -> i.open(LocalDateTime.now(ZoneId.of("Asia/Shanghai"))) ? "§a● 现在开放" : "§c● 暂未开放";
            case "time" -> time(i, LocalDateTime.now(ZoneId.of("Asia/Shanghai")));
            default -> null;
        };
    }

    static String time(Info i, LocalDateTime now) {
        if (i.from != null && !now.isBefore(i.to)) return "§7本次开放已经结束";
        if (i.from == null) return i.up ? "§7点击进入" : "§7开放时间待定";
        if (!i.up && !now.isBefore(i.from)) return "§e正在准备，请稍等";
        String end = i.to.toLocalDate().equals(i.from.toLocalDate()) ? CLOCK.format(i.to) : DAY.format(i.to);
        return i.up && !now.isBefore(i.from) ? "§7开到 §f" + DAY.format(i.to) : "§7开放时间 §f" + DAY.format(i.from) + " - " + end;
    }

    private Info look(String id) {
        boolean up = false; LocalDateTime from = null, to = null;
        try {
            for (String l : Files.readAllLines(root.resolve("servers").resolve(id).resolve("server.properties"), java.nio.charset.StandardCharsets.ISO_8859_1))
                if (l.startsWith("server-port=")) try (Socket s = new Socket()) { s.connect(new InetSocketAddress("127.0.0.1", Integer.parseInt(l.substring(12).trim())), 400); up = true; }
        } catch (Exception ignored) {}
        try {
            Path f = root.resolve("deploy").resolve("schedule.json");
            if (Files.exists(f)) {
                JsonObject e = JsonParser.parseString(Files.readString(f)).getAsJsonObject().getAsJsonObject(id);
                if (e != null && e.get("On").getAsBoolean()) { from = LocalDateTime.parse(e.get("From").getAsString(), IN); to = LocalDateTime.parse(e.get("To").getAsString(), IN); }
            }
        } catch (Exception ignored) {} // 部署器正好在写，下次再读
        return new Info(System.currentTimeMillis(), up, from, to);
    }
}
