package com.xtri6.grimstorage.gametest;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import com.xtri6.grimstorage.ClientConfig;
import com.xtri6.grimstorage.GrimStorage;
import com.xtri6.grimstorage.block.entity.AssemblerBlockEntity;
import com.xtri6.grimstorage.client.TerminalScreen;
import com.xtri6.grimstorage.menu.Menus;
import com.xtri6.grimstorage.menu.TerminalMenu;
import com.xtri6.grimstorage.storage.BulkKind;
import com.xtri6.grimstorage.storage.ItemKey;
import com.xtri6.grimstorage.storage.NetworkManager;
import com.xtri6.grimstorage.storage.StorageNetwork;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Dev-only: loads the system-check world in a real client and screenshots the screens in both themes. */
public final class ScreenshotCheck {
    private static final BlockPos BASE = new BlockPos(0, 220, 0);
    private static final Item[] SAMPLES = {Items.IRON_ORE, Items.RAW_IRON, Items.RAW_GOLD, Items.DIAMOND, Items.IRON_INGOT, Items.GOLD_NUGGET,
            Items.REDSTONE, Items.IRON_SWORD, Items.DIAMOND_PICKAXE, Items.BOW, Items.SHEARS, Items.IRON_CHESTPLATE, Items.DIAMOND_HELMET,
            Items.ELYTRA, Items.BREAD, Items.APPLE, Items.COOKED_BEEF, Items.CARROT, Items.BONE, Items.STRING, Items.ROTTEN_FLESH,
            Items.GUNPOWDER, Items.ENDER_PEARL, Items.WHEAT_SEEDS, Items.WHEAT, Items.OAK_SAPLING, Items.BONE_MEAL, Items.DANDELION,
            Items.BRICKS, Items.STONE_BRICKS, Items.GLASS, Items.OAK_STAIRS, Items.WHITE_WOOL, Items.COMPASS, Items.NAME_TAG,
            Items.HOPPER, Items.TORCH, Items.OAK_PLANKS};
    private record Shot(String name, boolean dark, Consumer<ServerPlayer> open, Runnable client) {}

    private static final List<Shot> SHOTS = new ArrayList<>();
    private static int tick;
    private static int index = -1;

    private ScreenshotCheck() {}

    private static int guiIndex = 0;

    /** One shot per machine and bus screen, each device on its own spot. Run with -Dgrimstorage.only=g. */
    private static void gui(String name, java.util.function.Supplier<net.minecraft.world.level.block.Block> block,
                            java.util.function.BiConsumer<ServerPlayer, BlockPos> open) {
        BlockPos at = new BlockPos(120, 230, 120).offset(3 * guiIndex++, 0, 0);
        SHOTS.add(new Shot(name, true, sp -> {
            sp.teleportTo(sp.serverLevel(), at.getX() + 0.5, at.getY() + 1.0, at.getZ() - 2.5, 0f, 0f);
            sp.serverLevel().setBlockAndUpdate(at, block.get().defaultBlockState());
        }, () -> {
            MinecraftServer server = Minecraft.getInstance().getSingleplayerServer();
            server.execute(() -> open.accept(server.getPlayerList().getPlayers().get(0), at));
        }));
    }

    private static void guiShots() {
        gui("g01_import_bus", () -> com.xtri6.grimstorage.Registration.IMPORT_BUS.get(), Menus::openBus);
        gui("g02_export_bus", () -> com.xtri6.grimstorage.Registration.EXPORT_BUS.get(), Menus::openBus);
        gui("g03_machine_bus", () -> com.xtri6.grimstorage.Registration.MACHINE_BUS.get(), Menus::openMachineBus);
        gui("g04_wireless_import_bus", () -> com.xtri6.grimstorage.Registration.WIRELESS_IMPORT_BUS.get(), Menus::openBus);
        gui("g05_wireless_export_bus", () -> com.xtri6.grimstorage.Registration.WIRELESS_EXPORT_BUS.get(), Menus::openBus);
        gui("g06_wireless_machine_bus", () -> com.xtri6.grimstorage.Registration.WIRELESS_MACHINE_BUS.get(), Menus::openMachineBus);
        gui("g07_drive", () -> com.xtri6.grimstorage.Registration.DRIVE.get(), Menus::openDrive);
        gui("g08_assembler", () -> com.xtri6.grimstorage.Registration.ASSEMBLER.get(), Menus::openAssembler);
        gui("g09_processing", () -> com.xtri6.grimstorage.Registration.PROCESSING_INTERFACE.get(), Menus::openProcessing);
        gui("g10_soul_infuser", () -> com.xtri6.grimstorage.Registration.SOUL_INFUSER.get(), Menus::openInfuser);
        gui("g11_stock_keeper", () -> com.xtri6.grimstorage.Registration.STOCK_KEEPER.get(), Menus::openStockKeeper);
        gui("g12_chest_link", () -> com.xtri6.grimstorage.Registration.CHEST_LINK.get(), Menus::openChestLink);
        gui("g13_emitter", () -> com.xtri6.grimstorage.Registration.REDSTONE_EMITTER.get(), Menus::openEmitter);
        gui("g14_controller", () -> com.xtri6.grimstorage.Registration.CONTROLLER.get(), Menus::openController);
        gui("g15_terminal", () -> com.xtri6.grimstorage.Registration.TERMINAL.get(), Menus::openTerminal);
        gui("g16_void_filter", () -> com.xtri6.grimstorage.Registration.VOID_FILTER.get(), Menus::openFilter);
        SHOTS.add(new Shot("w01_machines", true, sp -> gallery(sp, false), () -> {}));
        SHOTS.add(new Shot("w02_machines_close", false, sp -> gallery(sp, true), () -> {}));
        SHOTS.add(new Shot("w03_machines_dusk", false, sp -> showcase(sp, 13400L), () -> {}));
        SHOTS.add(new Shot("w04_machines_day", false, sp -> showcase(sp, 6000L), () -> {}));
        java.util.function.Consumer<ServerPlayer> atTerminal = sp -> {
            sp.teleportTo(sp.serverLevel(), 2.5, 220.6, 4.5, 200f, 15f);
            Menus.openTerminal(sp, BASE.offset(5, 0, 0));
        };
        Runnable craftTab = () -> {
            setField("all", false);
            setField("mode", null);
            setField("category", com.xtri6.grimstorage.client.ItemCategories.Category.CRAFTABLE);
            setField("seenRevision", -5);
        };
        SHOTS.add(new Shot("w06_craft_tab", true, atTerminal, craftTab));
        SHOTS.add(new Shot("w06_machines", true, atTerminal, () -> {
            craftTab.run();
            try {
                var screen = Minecraft.getInstance().screen;
                java.lang.reflect.Method m = screen.getClass().getDeclaredMethod("toggleMachines");
                m.setAccessible(true);
                m.invoke(screen);
            } catch (ReflectiveOperationException ex) {
                GrimStorage.LOGGER.error("[Shots] machines", ex);
            }
        }));
        SHOTS.add(new Shot("w06_order", true, atTerminal, () -> {
            craftTab.run();
            try {
                var screen = Minecraft.getInstance().screen;
                java.lang.reflect.Method m = screen.getClass().getDeclaredMethod("openCraft", TerminalMenu.Entry.class);
                m.setAccessible(true);
                m.invoke(screen, new TerminalMenu.Entry(ItemKey.of(new ItemStack(Items.CHEST)), 0, true, true));
            } catch (ReflectiveOperationException ex) {
                GrimStorage.LOGGER.error("[Shots] order", ex);
            }
        }));
        java.util.function.Consumer<ServerPlayer> twoRecipes = sp -> {
            var rm = sp.serverLevel().getRecipeManager();
            List<net.minecraft.world.item.crafting.RecipeHolder<?>> all = new java.util.ArrayList<>(rm.getRecipes());
            for (var out : List.of(Items.IRON_BARS, Items.CAULDRON, Items.BUCKET)) {
                var id = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("grimstorage", "shot_" + net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(out).getPath());
                var in = net.minecraft.core.NonNullList.withSize(6, net.minecraft.world.item.crafting.Ingredient.of(Items.IRON_INGOT));
                all.removeIf(h -> h.id().equals(id));
                all.add(new net.minecraft.world.item.crafting.RecipeHolder<>(id, new net.minecraft.world.item.crafting.ShapelessRecipe("",
                        net.minecraft.world.item.crafting.CraftingBookCategory.MISC, new ItemStack(out), in)));
            }
            rm.replaceRecipes(all);
            sp.connection.send(new net.minecraft.network.protocol.game.ClientboundUpdateRecipesPacket(rm.getOrderedRecipes()));
        };
        Runnable overSwap = () -> {
            // the mouse over the button, pressed once
            if (Minecraft.getInstance().screen != null) {
                for (var w : Minecraft.getInstance().screen.children()) {
                    if (w instanceof com.xtri6.grimstorage.client.ui.GrimButton b && "\u21c4".equals(b.getMessage().getString())) {
                        GrimStorage.LOGGER.info("[Shots] swap button visible={}", b.visible);
                        b.onPress();
                        b.setFocused(true);
                    }
                }
            }
        };
        SHOTS.add(new Shot("w07_swap", true, sp -> {
            twoRecipes.accept(sp);
            atTerminal.accept(sp);
            TerminalMenu m = (TerminalMenu) sp.containerMenu;
            for (int i = 0; i < 6; i++) {
                m.getSlot(m.gridStart + i).set(new ItemStack(Items.IRON_INGOT));
            }
        }, overSwap));
        SHOTS.add(new Shot("w07_swap_card", true, sp -> {
            twoRecipes.accept(sp);
            sp.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(com.xtri6.grimstorage.Registration.RECIPE_CARD.get()));
            sp.getMainHandItem().use(sp.serverLevel(), sp, net.minecraft.world.InteractionHand.MAIN_HAND);
            if (sp.containerMenu instanceof com.xtri6.grimstorage.menu.CardMenus.Recipe r) {
                r.setGhosts(true, List.of(0, 1, 2, 3, 4, 5), java.util.Collections.nCopies(6, new ItemStack(Items.IRON_INGOT)));
            }
        }, overSwap));
        // JEI's own + button on recipes that share their items: each has to give the recipe it was pressed on
        SHOTS.add(new Shot("w08_0_recipes", true, twoRecipes, () -> {}));
        for (String want : List.of("bucket", "iron_bars", "cauldron")) {
            SHOTS.add(new Shot("w08_jei_" + want, true, atTerminal, () -> JeiShots.transfer("grimstorage:shot_" + want, mezz.jei.api.constants.RecipeTypes.CRAFTING)));
        }
        SHOTS.add(new Shot("w08_jei_card", true, sp -> {
            sp.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(com.xtri6.grimstorage.Registration.RECIPE_CARD.get()));
            sp.getMainHandItem().use(sp.serverLevel(), sp, net.minecraft.world.InteractionHand.MAIN_HAND);
        }, () -> JeiShots.transfer("grimstorage:shot_bucket", mezz.jei.api.constants.RecipeTypes.CRAFTING)));
        SHOTS.add(new Shot("w08_z_hover", true, sp -> {
            atTerminal.accept(sp);
            TerminalMenu m = (TerminalMenu) sp.containerMenu;
            for (int i = 0; i < 6; i++) {
                m.getSlot(m.gridStart + i).set(new ItemStack(Items.IRON_INGOT));
            }
        }, () -> {
            var mc = Minecraft.getInstance();
            for (var w : mc.screen.children()) {
                if (w instanceof com.xtri6.grimstorage.client.ui.GrimButton b && "\u21c4".equals(b.getMessage().getString())) {
                    try {
                        for (String axis : List.of("xpos", "ypos")) {
                            var field = net.minecraft.client.MouseHandler.class.getDeclaredField(axis);
                            field.setAccessible(true);
                            field.setDouble(mc.mouseHandler, ((axis.equals("xpos") ? b.getX() : b.getY()) + 8) * mc.getWindow().getGuiScale());
                        }
                    } catch (ReflectiveOperationException ex) {
                        GrimStorage.LOGGER.error("[Shots] hover", ex);
                    }
                }
            }
        }));
        SHOTS.add(new Shot("w09_1_shut", true, atTerminal, () -> craftSections(null, true)));
        SHOTS.add(new Shot("w09_2_open", true, atTerminal, () -> craftSections("Weapons & Tools", true)));
        SHOTS.add(new Shot("w09_3_all", true, atTerminal, () -> craftSections("Weapons & Tools", false)));
        SHOTS.add(new Shot("w09_4_light", false, atTerminal, () -> craftSections("Weapons & Tools", false)));
        SHOTS.add(new Shot("w09_5_search", true, atTerminal, () -> {
            craftSections(null, true);
            try {
                var box = Minecraft.getInstance().screen.getClass().getDeclaredField("search");
                box.setAccessible(true);
                ((net.minecraft.client.gui.components.EditBox) box.get(Minecraft.getInstance().screen)).setValue("iron");
            } catch (ReflectiveOperationException ex) {
                GrimStorage.LOGGER.error("[Shots] search", ex);
            }
        }));
        SHOTS.add(new Shot("w09_6_guide", true, sp -> {}, () -> book(6, 0)));
        SHOTS.add(new Shot("w10_0_fill", true, sp -> {
            if (sp.serverLevel().getBlockEntity(BASE.offset(1, 0, 0)) instanceof com.xtri6.grimstorage.block.entity.DriveBlockEntity d) {
                for (int i = 0; i < d.cells().getSlots(); i++) {
                    if (d.cells().getStackInSlot(i).isEmpty()) {
                        d.cells().setStackInSlot(i, new ItemStack(com.xtri6.grimstorage.Registration.CELLS.get(com.xtri6.grimstorage.storage.CellTier.NETHERITE).get()));
                    }
                }
            }
        }, () -> {}));
        SHOTS.add(new Shot("w10_0_recipes", true, sp -> BigPack.fill(sp, NetworkManager.get(sp.serverLevel(), BASE)), () -> {}));
        for (int i = 1; i <= 4; i++) {
            SHOTS.add(new Shot("w10_0_wait" + i, true, sp -> {}, () -> {}));
        }
        SHOTS.add(new Shot("w10_1_shut", true, atTerminal, () -> craftSections(null, true)));
        SHOTS.add(new Shot("w10_2_mods", true, atTerminal, () -> {
            craftSections("Mods", true);
            setField("scroll", 7);
        }));
        SHOTS.add(new Shot("w10_2_live", true, atTerminal, () -> {
            craftSections("Weapons & Tools", true);
            // 9,000 shears come in while the tab is open
            var server = Minecraft.getInstance().getSingleplayerServer();
            server.execute(() -> NetworkManager.get(server.overworld(), BASE).insert(ItemKey.of(new ItemStack(Items.SHEARS)), 9000, false));
        }));
        SHOTS.add(new Shot("w10_3_all_open", true, atTerminal, () -> {
            craftSections("*", false);
            craftTiming();
        }));
        SHOTS.add(new Shot("w10_4_machines", true, atTerminal, () -> {
            craftSections(null, true);
            try {
                java.lang.reflect.Method m = TerminalScreen.class.getDeclaredMethod("toggleMachines");
                m.setAccessible(true);
                m.invoke(Minecraft.getInstance().screen);
            } catch (ReflectiveOperationException ex) {
                GrimStorage.LOGGER.error("[Shots] machines", ex);
            }
        }));
        SHOTS.add(new Shot("w11_0_warm", true, atTerminal, () -> orderWindow(Items.CHEST, "")));
        SHOTS.add(new Shot("w11_1_open", true, atTerminal, () -> orderWindow(Items.CHEST, "")));
        SHOTS.add(new Shot("w11_2_max", true, atTerminal, () -> orderWindow(Items.CHEST, "Max")));
        SHOTS.add(new Shot("w11_3_plus", true, atTerminal, () -> orderWindow(Items.CHEST, "+20", "+5")));
        SHOTS.add(new Shot("w11_4_minus", false, atTerminal, () -> orderWindow(Items.CHEST, "+50", "-20", "-1")));
        SHOTS.add(new Shot("w11_5_none", true, atTerminal, () -> orderWindow(Items.BEACON, "Max")));
        SHOTS.add(new Shot("w11_6_guide", true, sp -> {}, () -> book(6, 9)));
        for (int b = 0; b < 2; b++) {
            int button = b;
            SHOTS.add(new Shot("w12_click" + b, true, atTerminal, () -> {
                var screen = (TerminalScreen) Minecraft.getInstance().screen;
                setField("category", com.xtri6.grimstorage.client.ItemCategories.Category.ALL);
                // the third item in the list; its data changes on the client first, as the Relics mod does
                double x = screen.getGuiLeft() + 8 + 2 * 18 + 8, y = screen.getGuiTop() + 18 + 8;
                try {
                    var at = TerminalScreen.class.getDeclaredMethod("entryAt", double.class, double.class);
                    at.setAccessible(true);
                    var e = (TerminalMenu.Entry) at.invoke(screen, x, y);
                    e.key().stack().set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("changed"));
                    GrimStorage.LOGGER.info("[Shots] clicking {} x{}", e.key(), e.count());
                } catch (ReflectiveOperationException ex) {
                    GrimStorage.LOGGER.error("[Shots] click", ex);
                }
                screen.mouseClicked(x, y, button);
                screen.mouseReleased(x, y, button);
            }));
        }
        SHOTS.add(new Shot("w12_z", true, sp -> GrimStorage.LOGGER.info("[Shots] carried {}", sp.containerMenu.getCarried()), () -> {}));
        SHOTS.add(new Shot("w07_guide", true, sp -> {}, () -> book(3, 7)));
        SHOTS.add(new Shot("w06_guide", true, sp -> {}, () -> book(6, 0)));
        SHOTS.add(new Shot("w05_creative_battery", true, sp -> {
            sp.teleportTo(sp.serverLevel(), 2.5, 220.6, 4.5, 200f, 15f);
            var net = com.xtri6.grimstorage.storage.NetworkManager.get(sp.serverLevel(), BASE.offset(5, 0, 0));
            if (net != null && sp.serverLevel().getBlockEntity(BASE.offset(1, 0, 0)) instanceof com.xtri6.grimstorage.block.entity.DriveBlockEntity d) {
                d.cells().setStackInSlot(7, new ItemStack(com.xtri6.grimstorage.Registration.CREATIVE_ENERGY_BATTERY.get()));
            }
            Menus.openTerminal(sp, BASE.offset(5, 0, 0));
        }, () -> {
            setField("mode", BulkKind.ENERGY);
            setField("all", false);
        }));
        SHOTS.add(new Shot("w05_guide_energy", true, sp -> {}, () -> book(9, 5)));
        SHOTS.add(new Shot("w05_plates", false, ScreenshotCheck::plates, () -> {}));
        SHOTS.add(new Shot("g17_recipe_card", true, sp -> {
            sp.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(com.xtri6.grimstorage.Registration.RECIPE_CARD.get()));
            Menus.openRecipeCard(sp, InteractionHand.MAIN_HAND);
        }, () -> {}));
        SHOTS.add(new Shot("g18_processing_card", true, sp -> {
            sp.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(com.xtri6.grimstorage.Registration.PROCESSING_CARD.get()));
            Menus.openProcessingCard(sp, InteractionHand.MAIN_HAND);
        }, () -> {}));
    }

    private static void terminalWithGrid(ServerPlayer sp) {
        Menus.openTerminal(sp, BASE.offset(5, 0, 0));
        if (sp.containerMenu instanceof TerminalMenu m) {
            m.getSlot(m.gridStart).set(new ItemStack(Items.OAK_PLANKS, 12));
            m.getSlot(m.gridStart + 3).set(new ItemStack(Items.OAK_PLANKS, 12));
            m.broadcastChanges();
        }
    }

    public static void register(IEventBus modBus) {
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post e) -> onTick());
        if (System.getProperty("grimstorage.only", "").startsWith("w10")) {
            BigPack.register(modBus);
        }
        Runnable none = () -> {};
        BlockPos mb = new BlockPos(24, 230, 0);
        SHOTS.add(new Shot("m01_loading", true, sp -> {
            sp.serverLevel().setDayTime(6000);
            StorageNetwork n = NetworkManager.get(sp.serverLevel(), mb);
            if (n != null) {
                for (Item i : new Item[] {Items.RAW_IRON, Items.RAW_GOLD, Items.COAL, Items.SAND, Items.COBBLESTONE, Items.OAK_LOG, Items.BEEF}) {
                    n.insert(ItemKey.of(new ItemStack(i)), 32, false);
                }
            }
            sp.teleportTo(sp.serverLevel(), mb.getX() + 4.5, mb.getY() + 2.6, mb.getZ() + 4.5, 135f, 28f);
        }, none));
        guiShots();
        if (Boolean.getBoolean("grimstorage.emi")) {
            SHOTS.add(new Shot("e01_emi_terminal_search", true, sp -> {
                sp.teleportTo(sp.serverLevel(), 2.5, 220.6, 4.5, 200f, 15f);
                Menus.openTerminal(sp, BASE.offset(5, 0, 0));
            }, () -> com.xtri6.grimstorage.client.RecipeViewerSearch.set("plank")));
            SHOTS.add(new Shot("e02_emi_recipe_card", true, sp -> {
                sp.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(com.xtri6.grimstorage.Registration.RECIPE_CARD.get()));
                Menus.openRecipeCard(sp, InteractionHand.MAIN_HAND);
            }, () -> {
                boolean ok = Minecraft.getInstance().screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> s
                        && com.xtri6.grimstorage.compat.ViewerActions.recipeCard(s, net.minecraft.resources.ResourceLocation.parse("minecraft:chest"));
                GrimStorage.LOGGER.info("[Shots] EMI path recipe card written={} search sync available={}", ok,
                        com.xtri6.grimstorage.client.RecipeViewerSearch.available());
            }));
            return;
        }
        BlockPos mod = new BlockPos(24, 230, 24);
        SHOTS.add(new Shot("t01_guide_access", true, sp -> {}, () -> book(2, 5)));
        SHOTS.add(new Shot("t02_guide_variants", true, sp -> {}, () -> book(6, 2)));
        SHOTS.add(new Shot("t03_guide_ordering", true, sp -> {}, () -> book(6, 6)));
        SHOTS.add(new Shot("t04_guide_good_to_know", true, sp -> {}, () -> book(7, 5)));
        SHOTS.add(new Shot("t05_guide_chest_link", true, sp -> {}, () -> book(8, 3)));
        SHOTS.add(new Shot("t06_guide_emitter", true, sp -> {}, () -> book(8, 4)));
        SHOTS.add(new Shot("t07_guide_queue", true, sp -> {}, () -> book(3, 5)));
        SHOTS.add(new Shot("t08_guide_chains", true, sp -> {}, () -> book(7, 6)));
        SHOTS.add(new Shot("t09_guide_source", true, sp -> {}, () -> book(7, 7)));
        SHOTS.add(new Shot("s01_mod_machines", true, sp -> {
            sp.serverLevel().setDayTime(6000);
            sp.teleportTo(sp.serverLevel(), mod.getX() + 5.5, mod.getY() + 3.0, mod.getZ() + 4.5, 180f, 22f);
        }, none));
        SHOTS.add(new Shot("s02_access", true, sp -> {
            sp.teleportTo(sp.serverLevel(), mb.getX() + 2.5, mb.getY() + 1.0, mb.getZ() + 2.5, 135f, 20f);
            Menus.openController(sp, mb);
        }, () -> setField("accessOpen", true)));
        SHOTS.add(new Shot("s03_chest_link", true, sp -> Menus.openChestLink(sp, mb.west().south()), none));
        SHOTS.add(new Shot("s04_emitter", true, sp -> Menus.openEmitter(sp, mb.west().north()), none));
        SHOTS.add(new Shot("s05_preview", true, sp -> {
            sp.teleportTo(sp.serverLevel(), 2.5, 220.6, 4.5, 200f, 15f);
            Menus.openTerminal(sp, BASE.offset(5, 0, 0));
        }, ScreenshotCheck::openCraftDialog));
        for (boolean dark : new boolean[] {true, false}) {
            String n = dark ? "dark" : "light";
            SHOTS.add(new Shot("u01_uses_" + n, dark, sp -> openMachineTerminal(sp, mb), () -> openUses(Items.RAW_IRON)));
            SHOTS.add(new Shot("u02_machines_" + n, dark, sp -> {
                setStatic(TerminalScreen.class, "lastCategory", com.xtri6.grimstorage.client.ItemCategories.Category.CRAFTABLE);
                openMachineTerminal(sp, mb);
            }, () -> {
                invoke("toggleMachines");
                setStatic(TerminalScreen.class, "lastCategory", com.xtri6.grimstorage.client.ItemCategories.Category.ALL);
            }));
            SHOTS.add(new Shot("u03_book_" + n, dark, sp -> {}, () -> book(3, 4)));
        }
        SHOTS.add(new Shot("s06_pinned", true, sp -> {
            ClientConfig.setPinned(List.of("minecraft:diamond", "minecraft:bone", "minecraft:ender_pearl"));
            Menus.openTerminal(sp, BASE.offset(5, 0, 0));
        }, none));
        SHOTS.add(new Shot("s07_craft_toast", true, sp -> {
            StorageNetwork n = NetworkManager.get(sp.serverLevel(), BASE);
            if (n != null) {
                n.request(ItemKey.of(new ItemStack(Items.STICK)), 4, sp.getGameProfile().getName());
            }
        }, none));
        SHOTS.add(new Shot("s09_job_queue", true, sp -> {
            BlockPos chain = new BlockPos(48, 230, 48);
            var lvl = sp.serverLevel();
            lvl.setBlockAndUpdate(chain.below(), com.xtri6.grimstorage.Registration.TERMINAL.get().defaultBlockState());
            com.xtri6.grimstorage.storage.NetworkManager.markDirty();
            sp.teleportTo(lvl, chain.getX() + 0.5, chain.getY() - 1.0, chain.getZ() + 2.5, 180f, 20f);
            StorageNetwork n = NetworkManager.get(lvl, chain);
            if (n != null && net.neoforged.fml.ModList.get().isLoaded("mekanism")) {
                var dirty = com.xtri6.grimstorage.storage.BulkKey.chemical(net.minecraft.resources.ResourceLocation.parse("mekanism:dirty_iron"));
                n.insertBulk(dirty, 20_000, false);
                n.insertBulk(com.xtri6.grimstorage.storage.BulkKey.fluid(new net.neoforged.neoforge.fluids.FluidStack(
                        net.minecraft.world.level.material.Fluids.WATER, 1)), 200_000, false);
                ItemKey crystal = ItemKey.of(new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                        net.minecraft.resources.ResourceLocation.parse("mekanism:crystal_iron"))));
                n.request(crystal, 24, sp.getGameProfile().getName());
                n.request(crystal, 8, "Alice");
                if (n.jobs().size() == 2) {
                    n.jobAction(n.jobs().get(0).id(), StorageNetwork.JobAction.PAUSE);
                    n.jobAction(n.jobs().get(1).id(), StorageNetwork.JobAction.UP);
                }
            }
            Menus.openTerminal(sp, chain.below());
        }, () -> setField("jobs", true)));
        SHOTS.add(new Shot("s08_recipe_card_any", true, sp -> {
            sp.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(com.xtri6.grimstorage.Registration.RECIPE_CARD.get()));
            Menus.openRecipeCard(sp, InteractionHand.MAIN_HAND);
        }, () -> JeiShots.transfer("minecraft:chest", mezz.jei.api.constants.RecipeTypes.CRAFTING)));
    }

    /** A Soul Infuser with buses on two faces: one fed by cable from its side, one from its back. */
    private static void sideLinkScene(ServerPlayer sp) {
        var lvl = sp.serverLevel();
        lvl.setDayTime(6000);
        BlockPos o = BASE.offset(40, 14, 40);
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                lvl.removeBlock(o.offset(dx, 0, dz), false);
            }
        }
        var dir = com.xtri6.grimstorage.block.FacingDeviceBlock.All.FACING;
        lvl.setBlockAndUpdate(o.east(), com.xtri6.grimstorage.Registration.SOUL_INFUSER.get().defaultBlockState());
        // bus on the infuser's west face; cable comes in from the bus's north side
        lvl.setBlockAndUpdate(o, com.xtri6.grimstorage.Registration.IMPORT_BUS.get().defaultBlockState().setValue(dir, net.minecraft.core.Direction.EAST));
        lvl.setBlockAndUpdate(o.north(), com.xtri6.grimstorage.Registration.CABLE.get().defaultBlockState());
        lvl.setBlockAndUpdate(o.north().west(), com.xtri6.grimstorage.Registration.CABLE.get().defaultBlockState());
        lvl.setBlockAndUpdate(o.north().west(2), com.xtri6.grimstorage.Registration.CONTROLLER.get().defaultBlockState());
        // bus on the infuser's south face, cable to its back
        lvl.setBlockAndUpdate(o.east().south(), com.xtri6.grimstorage.Registration.IMPORT_BUS.get().defaultBlockState().setValue(dir, net.minecraft.core.Direction.NORTH));
        lvl.setBlockAndUpdate(o.east().south(2), com.xtri6.grimstorage.Registration.CABLE.get().defaultBlockState());
        lvl.setBlockAndUpdate(o.east().south(2).west(), com.xtri6.grimstorage.Registration.CABLE.get().defaultBlockState());
        lvl.setBlockAndUpdate(o.south(2).west(), com.xtri6.grimstorage.Registration.CABLE.get().defaultBlockState());
        lvl.setBlockAndUpdate(o.south().west(), com.xtri6.grimstorage.Registration.CABLE.get().defaultBlockState());
        sp.teleportTo(lvl, o.getX() - 1.8, o.getY() + 2.6, o.getZ() + 3.2, 215f, 38f);
    }

    private static void cableBuses(ServerPlayer sp) {
        var lvl = sp.serverLevel();
        lvl.setDayTime(6000);
        BlockPos o = BASE.offset(-40, 14, -40);
        for (int dx = -3; dx <= 5; dx++) {
            for (int dy = 0; dy <= 3; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    lvl.removeBlock(o.offset(dx, dy, dz), false);
                }
            }
        }
        var R = com.xtri6.grimstorage.Registration.CABLE;
        lvl.setBlockAndUpdate(o.west(), com.xtri6.grimstorage.Registration.CONTROLLER.get().defaultBlockState());
        lvl.setBlockAndUpdate(o.west(2), facingSouth(com.xtri6.grimstorage.Registration.DRIVE.get()));
        lvl.setBlockAndUpdate(o, facingSouth(com.xtri6.grimstorage.Registration.TERMINAL.get()));
        for (int i = 1; i <= 3; i++) {
            lvl.setBlockAndUpdate(o.east(i), R.get().defaultBlockState());
        }
        // chest at the end of the cable, with an Import Bus clipped onto the cable facing it
        lvl.setBlockAndUpdate(o.east(4), net.minecraft.world.level.block.Blocks.CHEST.defaultBlockState()
                .setValue(net.minecraft.world.level.block.ChestBlock.FACING, net.minecraft.core.Direction.SOUTH));
        com.xtri6.grimstorage.block.CableBlock.attachBus(lvl, o.east(3), net.minecraft.core.Direction.EAST, false);
        // cable up to a furnace, with an Export Bus feeding it
        lvl.setBlockAndUpdate(o.east(2).above(), R.get().defaultBlockState());
        lvl.setBlockAndUpdate(o.east(2).above(2), R.get().defaultBlockState());
        lvl.setBlockAndUpdate(o.east(2).above(2).north(), net.minecraft.world.level.block.Blocks.FURNACE.defaultBlockState());
        com.xtri6.grimstorage.block.CableBlock.attachBus(lvl, o.east(2).above(2), net.minecraft.core.Direction.NORTH, true);
        // and a free-standing bus for comparison
        lvl.setBlockAndUpdate(o.east(1).below(), net.minecraft.world.level.block.Blocks.BARREL.defaultBlockState());
        sp.teleportTo(lvl, o.getX() + 1.5, o.getY() + 2.5, o.getZ() + 5.5, 180f, 18f);
    }

    /** Sets a block's "facing" property toward the camera, whatever kind of facing it uses. */
    private static net.minecraft.world.level.block.state.BlockState facingSouth(net.minecraft.world.level.block.Block block) {
        var st = block.defaultBlockState();
        for (var prop : st.getProperties()) {
            if (prop.getName().equals("facing") && prop.getPossibleValues().contains(net.minecraft.core.Direction.SOUTH)) {
                @SuppressWarnings("unchecked")
                var dp = (net.minecraft.world.level.block.state.properties.Property<net.minecraft.core.Direction>) prop;
                return st.setValue(dp, net.minecraft.core.Direction.SOUTH);
            }
        }
        return st;
    }

    private static void gallery(ServerPlayer sp) {
        gallery(sp, false);
    }

    /** Every machine in one row and a second row, for the store and CurseForge pictures. {@code close} moves in tight. */
    private static void gallery(ServerPlayer sp, boolean close) {
        var lvl = sp.serverLevel();
        lvl.setDayTime(6000);
        BlockPos o = BASE.offset(30, 10, -10);
        net.minecraft.world.level.block.Block[] row1 = {com.xtri6.grimstorage.Registration.CONTROLLER.get(), com.xtri6.grimstorage.Registration.DRIVE.get(),
                com.xtri6.grimstorage.Registration.TERMINAL.get(), com.xtri6.grimstorage.Registration.ASSEMBLER.get(),
                com.xtri6.grimstorage.Registration.STOCK_KEEPER.get(), com.xtri6.grimstorage.Registration.VOID_FILTER.get(),
                com.xtri6.grimstorage.Registration.QUANTUM_LINK.get()};
        net.minecraft.world.level.block.Block[] row2 = {com.xtri6.grimstorage.Registration.INTERFACE.get(), com.xtri6.grimstorage.Registration.SOUL_INFUSER.get(),
                com.xtri6.grimstorage.Registration.PROCESSING_INTERFACE.get(), com.xtri6.grimstorage.Registration.REDSTONE_EMITTER.get(),
                com.xtri6.grimstorage.Registration.SOULITE_BLOCK.get(), com.xtri6.grimstorage.Registration.SOUL_GLASS.get(),
                com.xtri6.grimstorage.Registration.ECHO_SOULITE_ORE.get()};
        for (int i = 0; i < row1.length; i++) {
            lvl.setBlockAndUpdate(o.offset(i, 0, 0), facingSouth(row1[i]));
            lvl.setBlockAndUpdate(o.offset(i, 1, 0), facingSouth(row2[i]));
            lvl.setBlockAndUpdate(o.offset(i, -1, 0), com.xtri6.grimstorage.Registration.CABLE.get().defaultBlockState());
        }
        if (close) {
            sp.teleportTo(lvl, o.getX() + 3.5, o.getY() + 0.4, o.getZ() + 3.2, 180f, 4f);
        } else {
            sp.teleportTo(lvl, o.getX() + 3.5, o.getY() + 1.6, o.getZ() + 10.5, 180f, 8f);
        }
    }

    /** Every machine in two staggered rows on a dark floor, seen from above at an angle, so their top parts show. */
    private static void showcase(ServerPlayer sp, long time) {
        var lvl = sp.serverLevel();
        lvl.setDayTime(time);
        BlockPos o = BASE.offset(30, 10, 24);
        net.minecraft.world.level.block.Block[] front = {com.xtri6.grimstorage.Registration.CONTROLLER.get(),
                com.xtri6.grimstorage.Registration.DRIVE.get(), com.xtri6.grimstorage.Registration.TERMINAL.get(),
                com.xtri6.grimstorage.Registration.SOUL_INFUSER.get(), com.xtri6.grimstorage.Registration.ASSEMBLER.get(),
                com.xtri6.grimstorage.Registration.QUANTUM_LINK.get()};
        net.minecraft.world.level.block.Block[] back = {com.xtri6.grimstorage.Registration.STOCK_KEEPER.get(),
                com.xtri6.grimstorage.Registration.REDSTONE_EMITTER.get(), com.xtri6.grimstorage.Registration.PROCESSING_INTERFACE.get(),
                com.xtri6.grimstorage.Registration.INTERFACE.get(), com.xtri6.grimstorage.Registration.VOID_FILTER.get()};
        for (int x = -3; x <= 14; x++) {
            for (int z = -5; z <= 4; z++) {
                lvl.setBlockAndUpdate(o.offset(x, -1, z), net.minecraft.world.level.block.Blocks.POLISHED_DEEPSLATE.defaultBlockState());
                for (int y = 0; y <= 2; y++) {
                    lvl.removeBlock(o.offset(x, y, z), false);
                }
            }
        }
        for (int i = 0; i < front.length; i++) {
            lvl.setBlockAndUpdate(o.offset(i * 2, 0, 0), facingSouth(front[i]));
        }
        for (int i = 0; i < back.length; i++) {
            lvl.setBlockAndUpdate(o.offset(i * 2 + 1, 0, -2), facingSouth(back[i]));
        }
        sp.teleportTo(lvl, o.getX() + 5.5, o.getY() + 3.4, o.getZ() + 6.0, 180f, 30f);
    }

    /** The wired and wireless buses side by side, their backs to the camera. */
    private static void plates(ServerPlayer sp) {
        var lvl = sp.serverLevel();
        lvl.setDayTime(6000);
        BlockPos o = BASE.offset(30, 10, 44);
        net.minecraft.world.level.block.Block[] row = {com.xtri6.grimstorage.Registration.IMPORT_BUS.get(), com.xtri6.grimstorage.Registration.WIRELESS_IMPORT_BUS.get(),
                com.xtri6.grimstorage.Registration.EXPORT_BUS.get(), com.xtri6.grimstorage.Registration.WIRELESS_EXPORT_BUS.get(),
                com.xtri6.grimstorage.Registration.MACHINE_BUS.get(), com.xtri6.grimstorage.Registration.WIRELESS_MACHINE_BUS.get()};
        for (int i = 0; i < row.length; i++) {
            sp.getInventory().setItem(i + 1, new ItemStack(row[i]));
        }
        for (int x = -2; x <= 14; x++) {
            for (int z = -2; z <= 1; z++) {
                lvl.setBlockAndUpdate(o.offset(x, -1, z), net.minecraft.world.level.block.Blocks.POLISHED_DEEPSLATE.defaultBlockState());
                lvl.removeBlock(o.offset(x, 0, z), false);
            }
        }
        for (int i = 0; i < row.length; i++) {
            // stuck on a machine, seen from behind: the side a player looks at
            lvl.setBlockAndUpdate(o.offset(i, 0, -1), net.minecraft.world.level.block.Blocks.SMOOTH_STONE.defaultBlockState());
            lvl.setBlockAndUpdate(o.offset(i, 0, 0), row[i].defaultBlockState()
                    .setValue(com.xtri6.grimstorage.block.FacingDeviceBlock.All.FACING, net.minecraft.core.Direction.NORTH));
        }
        sp.teleportTo(lvl, o.getX() + 3.0, o.getY() - 0.6, o.getZ() + 3.2, 180f, 8f);
    }

    private static void pipes(ServerPlayer sp) {
        var lvl = sp.serverLevel();
        lvl.setDayTime(6000);
        BlockPos o = BASE.offset(-40, 14, 40);
        var dir = com.xtri6.grimstorage.block.FacingDeviceBlock.All.FACING;
        var pipe = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("grimpipes", "reaper_pipe"));
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -1; dz <= 3; dz++) {
                lvl.removeBlock(o.offset(dx, 0, dz), false);
            }
        }
        lvl.setBlockAndUpdate(o, com.xtri6.grimstorage.Registration.CONTROLLER.get().defaultBlockState());
        lvl.setBlockAndUpdate(o.east(), com.xtri6.grimstorage.Registration.CABLE.get().defaultBlockState());
        lvl.setBlockAndUpdate(o.west(), com.xtri6.grimstorage.Registration.CABLE.get().defaultBlockState());
        lvl.setBlockAndUpdate(o.east(2), com.xtri6.grimstorage.Registration.IMPORT_BUS.get().defaultBlockState().setValue(dir, net.minecraft.core.Direction.EAST));
        lvl.setBlockAndUpdate(o.west(2), com.xtri6.grimstorage.Registration.EXPORT_BUS.get().defaultBlockState().setValue(dir, net.minecraft.core.Direction.WEST));
        lvl.setBlockAndUpdate(o.east(3), net.minecraft.world.level.block.Blocks.FURNACE.defaultBlockState());
        lvl.setBlockAndUpdate(o.west(3), net.minecraft.world.level.block.Blocks.BLAST_FURNACE.defaultBlockState());
        lvl.setBlockAndUpdate(o.below(), com.xtri6.grimstorage.Registration.DRIVE.get().defaultBlockState());
        lvl.setBlockAndUpdate(o.east(2).south(3), net.minecraft.world.level.block.Blocks.BARREL.defaultBlockState());
        lvl.setBlockAndUpdate(o.west(2).south(3), net.minecraft.world.level.block.Blocks.CHEST.defaultBlockState());
        if (pipe != net.minecraft.world.level.block.Blocks.AIR) {
            SystemCheck.grimPipe(lvl, o.east(2).south(1), null);
            SystemCheck.grimPipe(lvl, o.east(2).south(2), net.minecraft.core.Direction.SOUTH);
            SystemCheck.grimPipe(lvl, o.west(2).south(1), net.minecraft.core.Direction.NORTH);
            SystemCheck.grimPipe(lvl, o.west(2).south(2), null);
        }
        sp.teleportTo(lvl, o.getX() + 0.5, o.getY() + 5.5, o.getZ() + 6.5, 180f, 48f);
    }

    private static void book(int chapter, int page) {
        try {
            Class<?> c = com.xtri6.grimstorage.client.guide.GuideScreen.class;
            java.lang.reflect.Field fc = c.getDeclaredField("lastChapter");
            java.lang.reflect.Field fp = c.getDeclaredField("lastPage");
            fc.setAccessible(true);
            fp.setAccessible(true);
            fc.set(null, chapter);
            fp.set(null, page);
        } catch (ReflectiveOperationException ex) {
            GrimStorage.LOGGER.error("[Shots] could not set page", ex);
        }
        com.xtri6.grimstorage.client.guide.GuideScreen.open();
    }

    /** Sets a field on the open screen (dev only, for screenshots). */
    /** Opens the order window and presses some of its buttons. */
    private static void orderWindow(Item what, String... press) {
        try {
            var screen = Minecraft.getInstance().screen;
            var open = TerminalScreen.class.getDeclaredMethod("openCraft", TerminalMenu.Entry.class);
            open.setAccessible(true);
            open.invoke(screen, new TerminalMenu.Entry(ItemKey.of(new ItemStack(what)), 0, true, true));
            var field = TerminalScreen.class.getDeclaredField("craft");
            field.setAccessible(true);
            Object popup = field.get(screen);
            var steps = popup.getClass().getDeclaredField("steps");
            steps.setAccessible(true);
            for (String p : press) {
                for (Object b : (List<?>) steps.get(popup)) {
                    if (((com.xtri6.grimstorage.client.ui.GrimButton) b).getMessage().getString().equals(p)) {
                        ((com.xtri6.grimstorage.client.ui.GrimButton) b).onPress();
                    }
                }
            }
        } catch (ReflectiveOperationException ex) {
            GrimStorage.LOGGER.error("[Shots] order window", ex);
        }
    }

    /** How long the Craftable tab takes to list everything again, and to draw. */
    private static void craftTiming() {
        try {
            var screen = Minecraft.getInstance().screen;
            var refresh = TerminalScreen.class.getDeclaredMethod("refresh", boolean.class);
            refresh.setAccessible(true);
            for (boolean keep : new boolean[] {false, true}) {
                double worst = 0, sum = 0;
                for (int i = 0; i < 30; i++) {
                    long t = System.nanoTime();
                    refresh.invoke(screen, keep);
                    double ms = (System.nanoTime() - t) / 1e6;
                    sum += ms;
                    worst = Math.max(worst, ms);
                }
                GrimStorage.LOGGER.info("[Shots] craftable tab: listing again (keep order {}) {} ms, worst {} ms", keep, String.format("%.1f", sum / 30),
                        String.format("%.1f", worst));
            }
            var listField = TerminalScreen.class.getDeclaredField("list");
            listField.setAccessible(true);
            Object list = listField.get(screen);
            var recount = list.getClass().getDeclaredMethod("recount", TerminalMenu.class);
            recount.setAccessible(true);
            var viewField = TerminalScreen.class.getDeclaredField("sections");
            viewField.setAccessible(true);
            Object view = viewField.get(screen);
            var build = view.getClass().getDeclaredMethod("build", list.getClass(), String.class, boolean.class);
            build.setAccessible(true);
            long c = System.nanoTime();
            for (int i = 0; i < 30; i++) {
                recount.invoke(list, ((TerminalScreen) screen).getMenu());
            }
            long b = System.nanoTime();
            for (int i = 0; i < 30; i++) {
                build.invoke(view, list, "", true);
            }
            GrimStorage.LOGGER.info("[Shots] craftable tab: new amounts {} ms, sections again {} ms", String.format("%.2f", (b - c) / 3e7),
                    String.format("%.1f", (System.nanoTime() - b) / 3e7));
            com.xtri6.grimstorage.client.ItemCategories.reset();
            var last = TerminalScreen.class.getDeclaredField("lastCategory");
            last.setAccessible(true);
            Object before = last.get(null);
            last.set(null, com.xtri6.grimstorage.client.ItemCategories.Category.CRAFTABLE);
            for (int i = 0; i < 4; i++) {
                var fresh = new TerminalScreen(((TerminalScreen) screen).getMenu(), Minecraft.getInstance().player.getInventory(), screen.getTitle());
                long t = System.nanoTime();
                fresh.init(Minecraft.getInstance(), screen.width, screen.height);
                GrimStorage.LOGGER.info("[Shots] craftable tab: opening {} ms", String.format("%.1f", (System.nanoTime() - t) / 1e6));
            }
            last.set(null, before);
        } catch (ReflectiveOperationException ex) {
            GrimStorage.LOGGER.error("[Shots] timing", ex);
        }
    }

    /** Opens the Craftable tab with every section shut but one. */
    private static void craftSections(String open, boolean only) {
        setField("all", false);
        setField("mode", null);
        setField("category", com.xtri6.grimstorage.client.ItemCategories.Category.CRAFTABLE);
        ClientConfig.setOnlyCanMake(only);
        var mc = Minecraft.getInstance();
        try {
            var type = mc.screen.getClass();
            var refresh = type.getDeclaredMethod("refresh");
            refresh.setAccessible(true);
            refresh.invoke(mc.screen);
            var field = type.getDeclaredField("sections");
            field.setAccessible(true);
            Object view = field.get(mc.screen);
            var fold = view.getClass().getDeclaredMethod("foldAll", boolean.class);
            fold.setAccessible(true);
            fold.invoke(view, "*".equals(open));
            var names = view.getClass().getDeclaredMethod("names");
            names.setAccessible(true);
            List<?> all = List.copyOf((java.util.Collection<?>) names.invoke(view));
            GrimStorage.LOGGER.info("[Shots] sections {}", all);
            var click = view.getClass().getDeclaredMethod("click", int.class);
            click.setAccessible(true);
            if (open != null && !"*".equals(open)) {
                click.invoke(view, all.indexOf(open));
            }
        } catch (ReflectiveOperationException ex) {
            GrimStorage.LOGGER.error("[Shots] sections", ex);
        }
    }

    private static void setField(String name, Object value) {
        var screen = Minecraft.getInstance().screen;
        if (screen == null) {
            return;
        }
        try {
            java.lang.reflect.Field f = screen.getClass().getDeclaredField(name);
            f.setAccessible(true);
            f.set(screen, value);
        } catch (ReflectiveOperationException ex) {
            GrimStorage.LOGGER.error("[Shots] could not set " + name, ex);
        }
    }

    private static void openMachineTerminal(ServerPlayer sp, BlockPos mb) {
        sp.teleportTo(sp.serverLevel(), mb.getX() + 2.5, mb.getY() + 1.0, mb.getZ() + 2.5, 135f, 20f);
        Menus.openTerminal(sp, mb);
    }

    private static void openUses(Item item) {
        if (Minecraft.getInstance().screen instanceof TerminalScreen ts) {
            for (TerminalMenu.Entry e : ts.getMenu().clientEntries) {
                if (e.key().item() == item) {
                    try {
                        Method m = TerminalScreen.class.getDeclaredMethod("openUses", TerminalMenu.Entry.class);
                        m.setAccessible(true);
                        m.invoke(ts, e);
                    } catch (ReflectiveOperationException ex) {
                        GrimStorage.LOGGER.error("[Shots] could not open uses", ex);
                    }
                    return;
                }
            }
        }
        GrimStorage.LOGGER.warn("[Shots] no {} to look up", item);
    }

    private static void invoke(String name) {
        try {
            Method m = TerminalScreen.class.getDeclaredMethod(name);
            m.setAccessible(true);
            m.invoke(Minecraft.getInstance().screen);
        } catch (ReflectiveOperationException ex) {
            GrimStorage.LOGGER.error("[Shots] could not call " + name, ex);
        }
    }

    private static void openSettings() {
        if (Minecraft.getInstance().screen instanceof TerminalScreen ts) {
            try {
                Method m = TerminalScreen.class.getDeclaredMethod("toggleSettings");
                m.setAccessible(true);
                m.invoke(ts);
            } catch (ReflectiveOperationException ex) {
                GrimStorage.LOGGER.error("[Shots] could not open settings", ex);
            }
        }
    }

    private static void guiScale(int scale) {
        Minecraft mc = Minecraft.getInstance();
        mc.options.guiScale().set(scale);
        mc.resizeDisplay();
    }

    private static void setStatic(Class<?> c, String field, Object value) {
        try {
            java.lang.reflect.Field f = c.getDeclaredField(field);
            f.setAccessible(true);
            f.set(null, value);
        } catch (ReflectiveOperationException ex) {
            GrimStorage.LOGGER.error("[Shots] could not set " + field, ex);
        }
    }

    private static void setMode(BulkKind mode) {
        try {
            java.lang.reflect.Field f = TerminalScreen.class.getDeclaredField("lastMode");
            f.setAccessible(true);
            f.set(null, mode);
        } catch (ReflectiveOperationException ex) {
            GrimStorage.LOGGER.error("[Shots] could not set mode", ex);
        }
    }

    private static void openCraftDialog() {
        if (Minecraft.getInstance().screen instanceof TerminalScreen ts) {
            for (TerminalMenu.Entry e : ts.getMenu().clientEntries) {
                if (e.craftable()) {
                    try {
                        Method open = TerminalScreen.class.getDeclaredMethod("openCraft", TerminalMenu.Entry.class);
                        open.setAccessible(true);
                        open.invoke(ts, e);
                    } catch (ReflectiveOperationException ex) {
                        GrimStorage.LOGGER.error("[Shots] could not open craft dialog", ex);
                    }
                    return;
                }
            }
        }
    }

    private static void onTick() {
        Minecraft mc = Minecraft.getInstance();
        MinecraftServer server = mc.getSingleplayerServer();
        if (mc.player == null || server == null) {
            return;
        }
        tick++;
        if (tick == 40) {
            server.execute(() -> {
                ServerPlayer sp = server.getPlayerList().getPlayers().get(0);
                sp.setGameMode(GameType.CREATIVE);
                sp.getAbilities().flying = true;
                sp.onUpdateAbilities();
                sp.teleportTo(sp.serverLevel(), 2.5, 220.6, 4.5, 200f, 15f);
                StorageNetwork net = NetworkManager.get(sp.serverLevel(), BASE);
                if (net != null) {
                    net.extract(ItemKey.of(new ItemStack(Items.GRAVEL)), 20000, false);
                    for (Item i : SAMPLES) {
                        net.insert(ItemKey.of(new ItemStack(i)), 1 + (i.hashCode() & 63), false);
                    }
                }
            });
        }
        if (tick < 120) {
            return;
        }
        int local = (tick - 120) % 40;
        if (local == 0) {
            index++;
            if (index == 0 && System.getProperty("grimstorage.only") != null) {
                String only = System.getProperty("grimstorage.only");
                SHOTS.removeIf(sh -> !sh.name().startsWith("m01") && !sh.name().startsWith(only));
            }
            if (index >= SHOTS.size()) {
                ClientConfig.setDark(true);
                GrimStorage.LOGGER.info("[Shots] done");
                mc.stop();
                return;
            }
            Shot shot = SHOTS.get(index);
            setMode(shot.name().contains("_xp") && !shot.name().contains("guide") ? BulkKind.EXPERIENCE : null);
            ClientConfig.setDark(shot.dark());
            if (mc.screen != null) {
                // the server closes the old menu itself when it opens the next one (a close packet could arrive late
                // and shut the new one instead)
                mc.setScreen(null);
            }
            server.execute(() -> shot.open().accept(server.getPlayerList().getPlayers().get(0)));
        } else if (local == 20 && index < SHOTS.size()) {
            SHOTS.get(index).client().run();
        } else if (local == 32 && index < SHOTS.size()) {
            Screenshot.grab(mc.gameDirectory, SHOTS.get(index).name() + ".png", mc.getMainRenderTarget(),
                    msg -> GrimStorage.LOGGER.info("[Shots] {}", msg.getString()));
            if (SHOTS.get(index).name().startsWith("w12_click")) {
                GrimStorage.LOGGER.info("[Shots] carried after the click: {}", mc.player.containerMenu.getCarried());
            }
        }
    }
}
