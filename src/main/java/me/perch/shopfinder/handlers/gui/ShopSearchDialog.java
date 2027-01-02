package me.perch.shopfinder.handlers.gui;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import me.perch.shopfinder.FindItemAddOn;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Evergreen Paper 26.3 Search Dialog for no-argument /wtb, /buy, /wts, and /sell.
 */
public final class ShopSearchDialog {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character('&')
            .hexColors()
            .build();

    private ShopSearchDialog() {}

    public static void open(Player player, boolean isBuying) {
        open(player, isBuying, null);
    }

    public static void open(Player player, boolean isBuying, String statusMessage) {
        String title = isBuying ? "&#48ab76Where To Buy" : "&#48ab76Where To Sell";
        String header = isBuying ? "&#48ab76Find Shops Selling Items" : "&#48ab76Find Shops Buying Items";
        String subtitle = isBuying
                ? "&fSearch all player shops by item, enchantment, potion, or tag.\n&7Typos are handled automatically!"
                : "&fFind players buying your items, sorted by highest price first.\n&7Typos are handled automatically!";
        Material iconMat = isBuying ? Material.EMERALD : Material.GOLD_INGOT;
        String baseCmd = isBuying ? "wtb" : "wts";
        String menuCmd = isBuying ? "wtbmenu" : "wtsmenu";

        List<DialogBody> bodies = new ArrayList<>();
        bodies.add(DialogBody.item(makeGlowingIcon(iconMat))
                .showDecorations(false)
                .showTooltip(false)
                .width(20)
                .height(20)
                .build());
        bodies.add(DialogBody.plainMessage(color("&8• " + title + " &8•"), 320));

        bodies.add(DialogBody.plainMessage(color(subtitle), 320));

        if (statusMessage != null && !statusMessage.isBlank()) {
            bodies.add(DialogBody.plainMessage(color(statusMessage), 320));
        }

        TextDialogInput queryInput = DialogInput.text("search_query",
                        color("&#48ab76Item Name &7(e.g. diamond, mending, speed, tags)"))
                .width(300)
                .maxLength(64)
                .initial("")
                .build();

        ClickCallback.Options opts = ClickCallback.Options.builder()
                .uses(ClickCallback.UNLIMITED_USES)
                .lifetime(Duration.ofMinutes(30))
                .build();

        List<ActionButton> buttons = new ArrayList<>();

        buttons.add(ActionButton.builder(color("&fSearch Shops"))
                .tooltip(color("&#48ab76Search Shops\n&fRuns &#7db597/" + baseCmd + " <item> &ffor your query above.\n\n&#7db597Click here &fto search."))
                .width(152)
                .action(DialogAction.customClick((res, aud) -> {
                    if (!(aud instanceof Player p)) return;
                    String raw = res.getText("search_query");
                    Bukkit.getScheduler().runTask(FindItemAddOn.getInstance(), () -> {
                        if (raw == null || raw.isBlank()) {
                            open(p, isBuying, "&cType an item name above, or use one of the quick buttons below.");
                            return;
                        }
                        p.closeDialog();
                        p.performCommand(baseCmd + " " + raw.trim());
                    });
                }, opts))
                .build());

        buttons.add(ActionButton.builder(color("&fSearch Held Item"))
                .tooltip(color("&#48ab76Search Held Item\n&fSearches shops for the item in your main hand.\n\n&#7db597Click here &fto search."))
                .width(152)
                .action(DialogAction.customClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(FindItemAddOn.getInstance(), () -> {
                            p.closeDialog();
                            p.performCommand(baseCmd + " hand");
                        });
                    }
                }, opts))
                .build());

        buttons.add(ActionButton.builder(color("&fSearch Inventory"))
                .tooltip(color("&#48ab76Search Inventory\n&fFinds shops matching any item in your inventory.\n\n&#7db597Click here &fto search."))
                .width(152)
                .action(DialogAction.customClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(FindItemAddOn.getInstance(), () -> {
                            p.closeDialog();
                            p.performCommand(baseCmd + " inv");
                        });
                    }
                }, opts))
                .build());

        buttons.add(ActionButton.builder(color("&fBrowse Categories"))
                .tooltip(color("&#48ab76Browse Categories\n&fOpens the visual category browser (/" + menuCmd + ").\n\n&#7db597Click here &fto browse."))
                .width(152)
                .action(DialogAction.customClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(FindItemAddOn.getInstance(), () -> {
                            p.closeDialog();
                            p.performCommand(menuCmd);
                        });
                    }
                }, opts))
                .build());

        buttons.sort(java.util.Comparator.comparingInt((ActionButton b) -> pixelWidth(b.label())).reversed());

        ActionButton closeBtn = ActionButton.builder(color("&#ffb3b3Close"))
                .tooltip(color("&#7db597Click here &fto close."))
                .width(120)
                .action(DialogAction.customClick((res, aud) -> {
                    if (aud instanceof Player p) {
                        Bukkit.getScheduler().runTask(FindItemAddOn.getInstance(), p::closeDialog);
                    } else {
                        aud.closeDialog();
                    }
                }, opts))
                .build();

        Dialog dialog = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(Component.empty())
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(bodies)
                        .inputs(List.of(queryInput))
                        .build())
                .type(DialogType.multiAction(buttons, closeBtn, 2)));

        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.2f, 1.3f);
        player.showDialog(dialog);
    }

    private static ItemStack makeGlowingIcon(Material mat) {
        ItemStack stack = new ItemStack(mat);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setEnchantmentGlintOverride(true);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private static int pixelWidth(Component component) {
        if (component == null) return 0;
        String plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(component);
        int w = 0;
        for (int i = 0; i < plain.length(); i++) {
            w += switch (plain.charAt(i)) {
                case 'i', '!', '.', ',', ':', ';', '|' -> 2;
                case '\'', 'l', '`' -> 3;
                case 'I', 't', ' ', '[', ']' -> 4;
                case '"', '*', '(', ')', '{', '}', '<', '>', 'f', 'k' -> 5;
                default -> 6;
            };
        }
        return w;
    }

    private static Component color(String raw) {
        if (raw == null || raw.isEmpty()) return Component.empty();
        return LEGACY.deserialize(raw);
    }
}
