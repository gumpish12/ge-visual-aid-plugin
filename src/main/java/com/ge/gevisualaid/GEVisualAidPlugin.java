package com.ge.gevisualaid;

import com.google.inject.Provides;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpExchange;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Actor;
import net.runelite.api.events.AnimationChanged;
import net.runelite.api.Animation;
import net.runelite.api.Client;
import net.runelite.api.CollisionData;
import net.runelite.api.GameState;
import net.runelite.api.GrandExchangeOffer;
import net.runelite.api.GrandExchangeOfferState;
import net.runelite.api.Item;
import net.runelite.api.ItemComposition;
import net.runelite.api.ItemContainer;
import net.runelite.api.NPC;
import net.runelite.api.NPCComposition;
import net.runelite.api.Perspective;
import net.runelite.api.Player;
import net.runelite.api.Prayer;
import net.runelite.api.Projectile;
import net.runelite.api.events.ProjectileMoved;
import net.runelite.api.gameval.DBTableID;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ObjectID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.SpotanimID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.Skill;
import net.runelite.api.DecorativeObject;
import net.runelite.api.DynamicObject;
import net.runelite.api.EnumComposition;
import net.runelite.api.GameObject;
import net.runelite.api.Renderable;
import net.runelite.api.GroundObject;
import net.runelite.api.ObjectComposition;
import net.runelite.api.Tile;
import net.runelite.api.TileItem;
import net.runelite.api.TileObject;
import net.runelite.api.WallObject;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.GrandExchangeOfferChanged;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.GameObjectSpawned;
import net.runelite.api.events.GameObjectDespawned;
import net.runelite.api.events.WallObjectSpawned;
import net.runelite.api.events.WallObjectDespawned;
import java.time.LocalDate;
import net.runelite.api.widgets.ComponentID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.RuneLiteProperties;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.game.WorldService;
import net.runelite.client.util.WorldUtil;
import net.runelite.http.api.worlds.World;
import net.runelite.http.api.worlds.WorldResult;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemStats;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.overlay.infobox.InfoBox;
import net.runelite.client.ui.overlay.infobox.InfoBoxManager;
import net.runelite.client.ui.overlay.infobox.Timer;

import javax.inject.Inject;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.FileWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import javax.swing.SwingUtilities;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
// 2.127 — hold your ground. Confirmed present in runelite-api-1.12.39 /
// client-1.12.39 with javap before being written, per the rule in CLAUDE.md:
// MenuOptionClicked.consume(), .getMenuOption(), KeyManager, HotkeyListener.
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.client.config.Keybind;
import net.runelite.client.input.KeyManager;
import net.runelite.client.util.HotkeyListener;

@Slf4j
@PluginDescriptor(
        name = "GE Visual Aid",
        description = "A Grand Exchange accessibility and notification assistant. " +
                "Draws configurable pulsing highlight overlays around active GE actions to assist players " +
                "with visual impairments. Plays audio beeps for action cues. Sends real-time notifications " +
                "via Discord and Pushover including priority alerts that bypass phone silent mode. " +
                "Tracks all 8 GE slots with live progress bars and persistent profit/loss history. " +
                "Outputs full GE state each tick for integration with assistive technology — from Philips Hue " +
                "lights that change colour when action is required, to haptic feedback devices that pulse when " +
                "your offer completes, to custom screen readers and voice announcement systems.",
        tags = {"accessibility", "ge", "grand exchange", "notification", "discord", "overlay", "visual"}
)
public class GEVisualAidPlugin extends Plugin
{
    @Inject private Client             client;
    @Inject private KeyManager         keyManager;   // 2.127 - hold your ground

    // ── 2.127 — HOLD YOUR GROUND ────────────────────────────────────────────
    //
    // While holdGroundHotkey is DOWN, a "Walk here" click is consumed, so an
    // attack click that misses a moving NPC does nothing instead of walking the
    // character off. Released, movement is completely normal.
    //
    // VOLATILE because the key events arrive on the AWT event thread and
    // onMenuOptionClicked is read on the client thread. Without it the client
    // thread could read a stale false and walk anyway - the one failure this
    // exists to prevent.
    //
    // IT FAILS OPEN BY CONSTRUCTION. Every way of going wrong - the key never
    // pressed, a lost release, the hotkey unset, the feature off, the skiller
    // dead mid-click - leaves holdGroundDown false and movement normal. The
    // inverse design (block by default, release to permit) would strand the
    // character on any one of those, which is not acceptable unattended.
    private volatile boolean holdGroundDown = false;

    // BUILT IN startUp, NOT HERE. A field initialiser referencing `config` is
    // an "illegal forward reference" - config is injected further down the
    // field list - and it failed the BUILD rather than misbehaving at runtime,
    // which is the right way round.
    private HotkeyListener holdGroundListener;

    /** 2.127 — published so /state can say whether the key is down right now. */
    boolean isHoldGroundDown() { return holdGroundDown; }

    // 2.110: ItemComposition is CLIENT STATE. Read from the HTTP thread it
    // does not throw - it returns nothing, so /item answered with a full set
    // of plausible rows reading no_such_item and -1, while getItemPrice
    // beside it worked because a price map is not client state. A
    // half-working read is worse than a failing one. ClientThread.invoke is
    // the right pump and unlike onGameTick it runs at the login screen too.
    @Inject private ClientThread       clientThread;
    @Inject private PluginManager      pluginManager;
    @Inject private GEVisualAidConfig  config;
    @Inject private OverlayManager     overlayManager;
    @Inject private GEVisualAidOverlay overlay;
    @Inject private GEVisualAidPanel   panel;
    @Inject private DiscordNotifier    discord;
    @Inject private PushoverNotifier   pushover;
    @Inject private SoundAlert         sound;
    @Inject private SessionTracker     session;
    @Inject private BondTracker        bondTracker;
    @Inject private ClientToolbar      clientToolbar;
    @Inject private ItemManager        itemManager;
    @Inject private InfoBoxManager      infoBoxManager;
    @Inject private ConfigManager       configManager;
    @Inject private WorldService        worldService;

    private Object           suggestionManager            = null;
    private Object           accountStatusManager         = null;
    private Object           suggestionPreferencesManager = null;
    // 2.92: linkToCopilot() only ever ran again when suggestionManager was
    // null, so a preferences manager that was absent at link time stayed
    // absent for the whole session. These four make it re-resolvable.
    private Plugin           copilotPlugin                = null;
    private Field            copilotPrefsField            = null;
    // 2.140: THE PREFS MANAGER IS NOT ON THE PLUGIN IN EVERY BUILD. Read live
    // from Credit's installed jar on 2026-11-05 with javap:
    // FlippingCopilotPlugin holds accountStatusManager, suggestionManager,
    // osrsLoginManager, flipManager, sessionManager, offerManager and the rest
    // - and NO field of a Preferences type at all. SuggestionPreferencesManager
    // exists as a class and is held one hop down, by AccountStatusManager.
    // So every copilot_* preference published blank with prefs_link=
    // no_field_found, which is the diagnosis working and the link still broken.
    // When this is set, the manager is at copilotPrefsField.get(
    // copilotPrefsOuterField.get(copilotPlugin)) - BOTH re-read every tick,
    // never cached as objects, per the 2.75 and 2.92 lessons.
    private Field            copilotPrefsOuterField       = null;
    private String           copilotPrefsRoute            = "not_linked";
    private int              copilotPrefsRetryTicks       = 0;
    private boolean          copilotPrefsWarned           = false;
    private Plugin           apmPlugin                    = null;
    private Object           profitCalculator             = null;  // com.flippingcopilot.util.ProfitCalculator
    // 2.144: the ROUTE to it, remembered as Fields and re-read every tick, for
    // exactly the reasons 2.75/2.92 give. Copilot deleted the holder we went
    // through (tooltipController) on 2026-12-06 and every hold went blank.
    private Field            copilotProfitHolderField     = null;  // field on the plugin
    private Field            copilotProfitField           = null;  // field on that holder
    private String           copilotProfitRoute           = "not_linked";
    private int              copilotProfitRetryTicks      = 0;
    private boolean          copilotProfitWarned          = false;
    // 2.144: WHY slot_N_copilot_profit is whatever it is. A row of zeros is the
    // one thing this field can publish that looks like an answer, and the EOD
    // Pushover adds it up, so "no method" and "nothing to sell" must not look
    // alike. Set only on slots actually asked about, so it reflects the last
    // real attempt rather than being reset to nothing by empty slots after it.
    private String           copilotSlotProfitSource      = "no_reading_yet";
    private NavigationButton navButton;

    private final SlotState[]     slots          = new SlotState[8];
    private final InventorySlot[] inventorySlots = new InventorySlot[28];


    private long inventoryValueGp = 0;
    private long bankValueGp      = 0;
    private long equipmentValueGp = 0;

    // 2.143: HAS A BANK CONTAINER EVER BEEN SEEN THIS SESSION?
    //
    // `bankValueGp` starts at 0 and `updateBank` only ever runs when the game
    // hands us a bank container — i.e. after the bank has been OPENED. So a
    // published `bank_value_gp=0` has meant two completely different things
    // with nothing to tell them apart: "the bank is empty" and "nobody has
    // opened the bank since this client started, so I have no idea".
    //
    // That zero is a term in `total_wealth_gp`, which the tracker samples every
    // five minutes into `wealth_snapshots` and which the capital-usage floor is
    // computed against. An unopened bank therefore UNDERSTATES wealth silently
    // and for as long as the client runs. This is the ambiguous zero this repo
    // keeps being bitten by, sitting in the one number used to decide how much
    // money to put on an account.
    private boolean bankSeen = false;

    private long lastInputMs   = System.currentTimeMillis();
    private long lastMouseTicks = 0;
    private long lastKeyTicks   = 0;
    private static final long LOGOUT_THRESHOLD_SECONDS = 1200; // 20 minutes

    private long   lastSuggestionChangeMs = 0;
    private String lastSuggestionKey      = "";

    private String  lastAction    = "";
    private String  lastItemName  = "";
    private boolean lastDumpAlert = false;
    private long    actionSinceMs = 0;

    // -----------------------------------------------------------------------
    // Login / connection state tracking (added for AHK login navigation)
    // -----------------------------------------------------------------------
    // Schema version for the .txt output. Bump when fields are added or
    // semantics change so consumers can negotiate compatibility.
    //  2.0 — initial plugin-driven login state (game_state, welcome_screen_visible, etc.)
    //  2.1 — Welcome screen detection rewritten to use GameState=LOGGING_IN
    //        as the primary signal (verified empirically), widget 378 scan
    //        widened, new diagnostic field visible_login_widgets added.
    //  2.2 — Logout file-path fix. Previously, writeRaw chose the output
    //        file based on the CURRENT logged-in player ("Gump12_ge_visual_aid.txt"
    //        when in-game, "ge_visual_aid.txt" when not). After logout the
    //        named file went stale forever — consumers monitoring it kept
    //        seeing logged_in=true. Now we track lastKnownPlayerName and
    //        when no current player is present we write to BOTH the generic
    //        ge_visual_aid.txt AND the last-known-named file, so any
    //        consumer watching either path sees the current state.
    //  2.3 — Staleness fix (attempted via ClientTick). RuneLite's GameTick
    //        event only fires when GameState=LOGGED_IN, so after logout/
    //        disconnect the plugin wrote the .txt ONCE (on state change)
    //        and then went silent until the next state change. Tried
    //        subscribing to ClientTick at 1Hz throttle — but empirical
    //        test (Gump12, 2026-05-28) showed ClientTick ALSO appears to
    //        be gated on the in-game loop in this RuneLite version: the
    //        timestamp stayed frozen between actual state transitions.
    //        See v2.4 for the working fix.
    //  2.4 — Real staleness fix using ScheduledExecutorService. A Java-
    //        level scheduled task fires every 1000ms independent of any
    //        RuneLite event loop. While LOGGED_IN it returns immediately
    //        (GameTick already handles in-game writes). When not LOGGED_IN
    //        it calls writeLoggedOut() so the timestamp stays current.
    //        Scheduler started in startUp() and cancelled in shutDown()
    //        so it cleans up properly when the plugin is disabled.
    //  2.5 — Added portfolio_unrealised_profit field, pulled from
    //        Flipping Copilot via the same reflection chain we already
    //        use for profitCalculator. Path:
    //          profitCalculator
    //            .portfolioStateRS       (field, type PortfolioStateRS)
    //            .get()                  (ReactiveStateImpl, returns PortfolioState)
    //            .getSummaryData()       (PortfolioSummaryData)
    //            .getUnrealizedProfit()  (long, raw gp)
    //        Returns 0 if any link in the chain is null or throws, so
    //        the plugin degrades safely if Flipping Copilot renames a
    //        field in a future release.
    //  2.6 — Extended portfolio block with the remaining four
    //        PortfolioSummaryData fields, each with a portfolio_ prefix
    //        so they coexist with (not replace) the existing wealth
    //        fields the plugin already computes:
    //          portfolio_market_value    ← getPortfolioMarketValue()
    //          portfolio_cash_value      ← getCashValue()
    //          portfolio_assets_value    ← getAssetsValue()
    //          portfolio_locked_buy_cash ← getLockedBuyCash()
    //        Single reflection traversal per write — getPortfolioSummary()
    //        grabs the whole PortfolioSummaryData and returns a long[5]
    //        consumed by all five emit lines. Same null-safe degradation
    //        as v2.5.
    //  2.7 — Bug fix for the untracked-inventory alert. v2.6 treated
    //        "item ID is a key in itemCardDataByItemId" as "item is
    //        in the portfolio" — wrong. That map contains entries for
    //        every item FC knows about (including inventory items not
    //        currently being flipped); the actual in/out flag is
    //        isInPortfolio on each PortfolioItemCardData value.
    //        Observed symptom: user added Earth orb to portfolio in
    //        FC's UI, but the untracked list kept reporting it because
    //        the map entry was created with isInPortfolio=false long
    //        before the user's "add" action set the flag to true —
    //        v2.6 saw the key both before and after and changed nothing.
    //
    //        v2.7 iterates the map entries and reads each value's
    //        isInPortfolio flag (also accepts portfolioQuantity>0 as a
    //        partial-portfolio safety). Adds two diagnostic counters so
    //        you can cross-check against FC's panel:
    //          portfolio_known_item_count    — entries in the map total
    //          portfolio_in_portfolio_count  — entries marked tracked
    //  2.8 — Partial bug fix + per-item diagnostic. v2.7 caught three
    //        of four reported untracked items (Teleport, Virtus robe
    //        bottom, Virtus mask) but missed Earth orb specifically.
    //        Theory: stackable consumables like Earth orb get added to
    //        FC with isPartiallyInPortfolio=true rather than
    //        isInPortfolio=true (since the user typically adds a few
    //        out of a stack), and v2.7 only checked isInPortfolio.
    //
    //        Two changes:
    //          • Tracking check now also accepts isPartiallyInPortfolio
    //            and notInPortfolioQuantity < runeliteInventoryQuantity
    //            as positive signals. An item is tracked if ANY of the
    //            four FC-side indicators say so.
    //          • New diagnostic field untracked_inv_card_data emits the
    //            FC card-data state for each item still in the alert
    //            list, so we can verify exactly what FC reports for the
    //            stubborn Earth orb case. Format:
    //            slot:id:known=y/n:inPort=y/n:partial=y/n:portQty=N
    //            pipe-separated rows.
    //        If after v2.8 the diagnostic shows known=y but all four
    //        flags stay negative after the user's "add Earth orb"
    //        action, FC stores that intent somewhere outside
    //        PortfolioItemCardData and we need to look elsewhere.
    //  2.9 — Real fix for the Earth-orb case. v2.8 diagnostic confirmed
    //        the suspicion: Earth orb has known=n after "add to
    //        portfolio" — FC never created a PortfolioItemCardData
    //        entry for it. Looking at the FC class graph clarified
    //        why: itemCardDataByItemId only contains items FC has
    //        enough state to build a card for (inventory items that
    //        are also in the server's portfolio list, items in
    //        offers, etc.). Stackable consumables that are JUST added
    //        to the portfolio without other state don't get a card —
    //        but they DO get added to the server-side portfolioItems
    //        list, which is exposed at:
    //          suggestionManager.getSuggestion().portfolioItems
    //        (a List<Suggestion.PortfolioItem>, each with an itemId).
    //
    //        v2.9 now reads BOTH sources and unions them — an item is
    //        considered tracked if it's flagged in card-data OR if
    //        its ID appears in the suggestion's portfolioItems list.
    //        The diagnostic now also includes a suggPort=y/n flag so
    //        we can see which source flagged the item (or didn't).
    //  2.10 — Earth orb STILL untracked after add action. Diagnostic
    //        confirmed Earth orb has both known=n AND suggPort=n —
    //        the 654 items in the suggestion's portfolioItems list
    //        do NOT include item 576. So FC's "add Earth orb to
    //        portfolio" UI action writes neither the card map nor
    //        the suggestion list. Working theory: for items that
    //        don't have card-data state, the action mutates the
    //        BLOCKED items list (removing Earth orb from blocked =
    //        making it available for flipping). The plugin already
    //        reads blockedItems for the copilot_blocked_items_count
    //        field, so the reflection path is established.
    //
    //        Two changes in v2.10:
    //          • New inv_full_diag field emits FC state for EVERY
    //            inventory item (non-empty, non-coins), not just
    //            those flagged as untracked. Lets you compare the
    //            misbehaving Earth orb row side-by-side with items
    //            that DO work correctly.
    //          • Each row in both inv_full_diag and the existing
    //            untracked_inv_card_data now includes blocked=y/n
    //            for that item, plus a new
    //            portfolio_blocked_item_count summary field.
    //
    //        Tracking logic UNCHANGED in v2.10. The point of this
    //        version is to gather the data needed to decide whether
    //        "not in blocked list" is the right signal to fold in.
    //        If the diagnostic shows Earth orb flipping blocked=y→n
    //        when you click "add to portfolio", v2.11 will add that
    //        as a tracking source. If blocked doesn't move either,
    //        we need to look at toggleItemPortfolioAsync's response
    //        cache or somewhere else again.
    //  2.11 — REAL real fix for the Earth-orb case. The actual cause
    //        was noted/unnoted item-ID mismatch, not anything we'd
    //        guessed. Earth orb in inventory is item ID 576 (NOTED
    //        form, stackable). FC's portfolio stores the UNNOTED ID
    //        (575). My checks against the portfolio failed because
    //        576 ≠ 575. The other items the user added (Teleport,
    //        Virtus pieces) happened to be either always-unnoted or
    //        had their inventory IDs match the unnoted form FC uses,
    //        so they worked by coincidence.
    //
    //        FC's own InventorySlotTooltipDataProvider does the
    //        conversion via:
    //          itemController.toUnnotedItemId(rawInventoryId)
    //        before looking the item up in the portfolio. We now
    //        do the same — grab itemController via reflection from
    //        accountStatusManager (already linked in linkToCopilot),
    //        call toUnnotedItemId on each inventory item ID, and
    //        use that converted ID for ALL portfolio comparisons
    //        (card-data map keys, suggestion portfolioItems lookup).
    //
    //        Also simplified the tracking check now that we know
    //        isInPortfolio() returns (portfolioQuantity > 0) — the
    //        v2.8 four-way check collapses down to just that, plus
    //        the suggestion-list union from v2.9.
    //
    //        Diagnostic adds an "unnoted=N" field so you can see
    //        the converted ID alongside the raw inventory ID — and
    //        verify the conversion is actually firing.
    //        (v2.10's blocked-list theory wasn't tested and was
    //        almost certainly wrong, as the user pointed out.)
    //  2.12 — Remove the v2.9 suggestion-list union. User report
    //        showed 653 items in Suggestion.portfolioItems but only
    //        1 with isInPortfolio=true. 4 inventory items the user
    //        expected to see flagged as untracked were silently
    //        absorbed by the 653 union — they were items the user
    //        had flipped historically but were no longer in the
    //        active portfolio (portfolioId<0 = ghost/disappeared
    //        per the FC source).
    //
    //        Root cause: v2.9 was a workaround for the Earth-orb
    //        case while the actual fix was v2.11's unnoted-ID
    //        conversion. With v2.11 in place, cardData's
    //        isInPortfolio() flag is the canonical "currently in
    //        portfolio" signal — exactly the pattern
    //        InventorySlotTooltipDataProvider uses internally. The
    //        suggestion list adds noise (historical items) without
    //        adding signal.
    //
    //        Three changes in v2.12:
    //          • trackedIds no longer unions in suggestionIds. The
    //            set is now built purely from cardData entries with
    //            isInPortfolio=true.
    //          • cardDataSaysTracked() simplified from a four-flag
    //            OR to a single isInPortfolio() check. The other
    //            three checks were mathematically redundant given
    //            isInPortfolio() = (portfolioQuantity > 0) and
    //            isPartiallyInPortfolio() ⟹ isInPortfolio().
    //          • Diagnostic still emits suggPort=y/n per item so
    //            historical portfolio membership is visible if
    //            useful for debugging, but doesn't drive tracking.
    //  2.13 — Added a local HTTP server (com.sun.net.httpserver, no extra
    //         dependencies) serving the exact same state string at
    //         http://127.0.0.1:<port>/state. writeRaw now publishes the
    //         body to a volatile in-memory string FIRST (before the file
    //         output gate), so the endpoint never serves a partially
    //         written or stale buffer and stays current even when file
    //         output is disabled. The .txt file behaviour (including the
    //         v2.2 player-named dual-write) is unchanged. Port and an
    //         enable toggle live in the new HTTP Server config section
    //         (default 8081). The served payload is byte-identical to the
    //         .txt, so plugin_output_version semantics are unchanged.
    //  2.14 — Login notice detection. The OSRS login screen draws its
    //         server-update / client-out-of-date message boxes directly on
    //         the login canvas (not via widgets), so getLoginScreenMessage()
    //         and the widget scan can never see them and login_screen_message
    //         stays blank on those screens. Added two fields derived from
    //         getLoginIndex() so consumers can tell a notice page apart from
    //         a plain credentials screen:
    //           login_state_label   — CREDENTIALS / AUTHENTICATOR /
    //                                 SERVER_MESSAGE / INDEX_<n> / IN_GAME
    //           login_notice_visible — true when a notice/message box is up
    //         Confirmed indices: 2=credentials, 4=authenticator,
    //         24=server message box. Other screens emit INDEX_<n> so a new
    //         one can be mapped the first time it is seen. The box TEXT is
    //         still unreadable plugin-side, so distinguishing a recoverable
    //         "servers updating" notice from a "must restart" notice that
    //         shares an index still relies on the AHK pixel checks.
    //  2.15 — Two changes. (1) Single-file output: writeRaw now always
    //         writes one ge_visual_aid.txt regardless of login state. The
    //         v2.2 account-prefixed file and logged-out dual-write are gone,
    //         so consumers watch exactly one always-current path (removes the
    //         stale-named-file bug class). HTTP /state is unaffected.
    //         (2) login_index 10 mapped to CREDENTIALS — this client
    //         (revision 238) reports 10 for the standard username/password
    //         screen, not the 2 listed in the RuneLite API docs (confirmed
    //         from a clean-login dump). Index 2 remains mapped too.
    //  2.16 — Login label correction. v2.15 wrongly labelled login_index
    //         2/10 as CREDENTIALS. This client logs in via the Jagex
    //         launcher (a "Play Now / <account>" button, no username/
    //         password form), and index 10 is reported on BOTH that login
    //         screen and the welcome screen — so it is a screen-agnostic
    //         "ordinary logged-out" state, not a credentials form. Relabelled
    //         2/10 to NORMAL. Use game_state / welcome_screen_visible to
    //         distinguish the login screen from the welcome screen; use
    //         login_notice_visible / SERVER_MESSAGE for the notice boxes.
    //  2.20 — target_price always -1 / offer never confirms. With 2.19 the
    //         state file kept updating through the offer screen, but the flip
    //         still could not complete: every capture showed target_price=-1
    //         and pending_actions stuck on set_price, never reaching confirm.
    //
    //         CAUSE: not a renamed getter — a WIDENED TYPE. Copilot changed
    //         the suggestion price to 64-bit (its own wire format writes
    //         int64 for price while itemId/quantity stay int32, and the JSON
    //         field it replaced was literally named "price64"). getIntSafe()
    //         did a hard `(int) invoke(...)` cast, and casting a boxed Long
    //         to Integer throws ClassCastException — swallowed by the catch,
    //         returning -1. Every other suggestion getter still returns int,
    //         which is why only the price failed.
    //
    //         KNOCK-ON: sugPrice was permanently -1, so
    //         `offerPrice != sugPrice` was always true, set_price stayed
    //         pending forever and the `pending.isEmpty() -> confirm` branch
    //         was unreachable. Hence "never presses enter".
    //
    //         FIX: getIntSafe() now unboxes via Number.intValue() instead of
    //         a hard (int) cast, so it accepts int, long, short or any other
    //         numeric return type. One helper, both call sites (the
    //         target_price field in resolveAndWrite and sugPrice in
    //         resolveOfferScreen). Non-numeric or missing still returns -1 as
    //         before, so no behaviour changes anywhere it already worked.
    //
    //  2.19 — THE ACTUAL 2026-07-24 HANG FIX (2.18 diagnosed it wrongly).
    //         Symptom: while the GE offer screen was open the plugin wrote NO
    //         .txt at all — the file froze on the last home-screen write and
    //         only resumed once the offer screen was closed. The AHK script
    //         treats the state file as authoritative, so it kept being told to
    //         repeat the click that opened the offer screen, saw "stale", and
    //         went inert until the account disconnected.
    //
    //         MECHANISM: getOpenSlot() (varbit 4439) correctly routes to
    //         resolveOfferScreen() when a slot is open. That method read the
    //         Copilot suggestion with RAW invoke():
    //             invoke(sug,"offerType"/"getItemId"/"getPrice"/"getQuantity")
    //         invoke() throws if a method is missing. resolveAndWrite() then
    //         propagated the throw to onGameTick(), whose catch block only
    //         logged and returned — and every write in resolveAndWrite happens
    //         AFTER this point, so nothing was ever written. Note that
    //         resolveAndWrite() reads the SAME getters via the safe wrappers
    //         (getStringSafe/getIntSafe), which swallow the failure and return
    //         -1 — which is exactly why every capture shows target_price=-1.
    //
    //         FIXES:
    //         (a) resolveOfferScreen() now uses getStringSafe/getIntSafe for
    //             the four suggestion getters, matching resolveAndWrite().
    //         (b) A thrown resolve can no longer freeze the state file:
    //             onGameTick() now falls back to writeResolveFailureState(),
    //             which rebuilds ui/slot/inventory sections independently
    //             (each individually guarded) and writes an idle payload plus
    //             a resolve_error= field. The file therefore keeps ticking
    //             even while something upstream is broken, so the script sees
    //             live state instead of a frozen one.
    //         (c) onGameTick() logs the FULL stack trace instead of just
    //             e.getMessage(), so the offending method/class is visible in
    //             client.log.
    //
    //  2.18 — TWO FIXES for the 2026-07-24 all-VM hang (script clicked the
    //         suggested inventory/buy slot, the offer screen opened, and the
    //         plugin then reported the SAME action forever, so the AHK script
    //         saw "stale" and went inert until the account disconnected):
    //
    //         (a) OFFER SCREEN NOT DETECTED. geOfferScreen was
    //             isVisible(465, 26) — a hardcoded widget child index. That
    //             index moved, so with the offer screen plainly open the
    //             plugin emitted ge_offer_screen=false / ge_offer_type=none /
    //             ge_slot_open=0, and never advanced past the click that
    //             opened it. Now primarily driven by varbit 4439 (the GE slot
    //             currently being configured, 0 = none) — the exact signal
    //             getOpenSlot() already used, and stable across widget
    //             reshuffles. The widget check is retained as a secondary.
    //
    //         (b) COPILOT PREFERENCES ALL BLANK. linkToCopilot() looked up
    //             only the field names "preferencesManager" and
    //             "suggestionPreferencesManager" on FlippingCopilotPlugin;
    //             both returned null after a Copilot refactor, so
    //             suggestionPreferencesManager stayed null and every
    //             copilot_* preference emitted blank (risk level, timeframe,
    //             reserved slots, min profit, blocked count, profile).
    //             Confirmed from field output: sell_only/dump_mode/f2p_only
    //             read "false" while the rest were empty — the exact
    //             signature of the null branch, not the exception branch.
    //             Now falls back to scanning the plugin's fields by TYPE for
    //             one whose class name contains "Preferences", so a future
    //             rename cannot silently blank these again. Logs which field
    //             matched.
    //
    //  2.17 — Mapped login_index 9 to CLIENT_UPDATE: the "RuneScape has
    //         been updated / please restart RuneLite" notice box, which
    //         appears after clicking OK on a 24 server-update box once the
    //         client is out of date. It needs a RuneLite restart, not a
    //         retry. Confirmed from a live dump. 9 and 24 use different
    //         indices, so login_state_label now distinguishes the
    //         recoverable (SERVER_MESSAGE) from the restart-required
    //         (CLIENT_UPDATE) case with no pixel check. login_notice_visible
    //         is now true for both 9 and 24.
    //  2.21 — Scene / tile / camera block. Four additions, all cached on the
    //         client thread by updateSceneState() (called first thing in
    //         onGameTick) and served from a volatile string, so the HTTP
    //         handler and the off-thread idle writer never touch client state.
    //         A scene_age_ms field is emitted alongside so consumers can tell
    //         live geometry from a stale cache.
    //
    //         (A) detached_camera — read straight off the Client via
    //             getOculusOrbState(). The Detached Camera plugin does not
    //             hold this state itself, it only calls setOculusOrbState(),
    //             so no plugin-to-plugin lookup is needed or possible.
    //
    //         (B) hover_* — world coordinates of the tile under the mouse.
    //             getSelectedSceneTile() is NOT used: it returns the last
    //             RIGHT-CLICKED tile unless something calls setCheckClick /
    //             setMouseCanvasHoverPosition every frame (which is what the
    //             Tile Indicators plugin does, and which would mutate shared
    //             client state). Instead we scan the scene the way the
    //             world-location plugin does — canvas tile polygons tested
    //             against getMouseCanvasPosition() — with a cheap centre-point
    //             reject first so only a handful of tiles build a polygon.
    //             hover_valid=false whenever the mouse is off-scene or over
    //             UI; stale coordinates are never emitted.
    //
    //         (C) wp_<name>_* — named waypoints resolved from world tile to
    //             ABSOLUTE DESKTOP PIXELS every tick. Configure them in the
    //             new "Scene & Tiles" config section as
    //             name:x:y[:plane], comma or newline separated. Each emits a
    //             centre point plus the tile's bounding box, using exactly
    //             the same canvas-origin + DPI-scale maths already proven by
    //             buildClerkState(). This is the field that lets a consumer
    //             stop holding hardcoded screen boxes: it asks where a tile
    //             is right now instead of where it was when captured.
    //             wp_<name>_state is one of ok / offscreen / offscene /
    //             not_loaded / instanced / offline, never a silent 0,0.
    //
    //         (D) aggro_* — NPC aggression timer. There is no client-side
    //             API for this; the server holds it. Per the RuneLite wiki,
    //             the game remembers two tiles and resets the 10-minute timer
    //             when you move more than 10 steps from BOTH, moving the
    //             older tile under you. We track those two anchors the same
    //             way, and — also per the wiki — we can only know where they
    //             are after observing a jump big enough to guarantee a reset
    //             (a teleport, dungeon entrance or loading zone). Until then
    //             aggro_known=false and aggro_state=UNKNOWN rather than a
    //             confidently wrong countdown. Reset on every login.
    //  2.22 — Two changes, both from field feedback.
    //
    //         (1) AGGRESSION TIMER NOW READS RUNELITE'S OWN. v2.21 re-derived
    //             the 10-minute timer from scratch. It did not need to. The
    //             NPC Aggression Timer plugin (package npcunaggroarea, not
    //             npcaggroarea) publishes an AggressionTimer InfoBox, which
    //             extends the public Timer class and exposes getEndTime().
    //             So we walk InfoBoxManager.getInfoBoxes(), find it by class
    //             name, and report the exact instant RuneLite is counting
    //             down to — the same number shown on screen, using their
    //             calibration logic rather than ours.
    //
    //             It is an InfoBox, not a widget, which is why a widget
    //             lookup would never have found it.
    //
    //             Requires the NPC Aggression Timer plugin to be enabled
    //             with "Show timer" on. Three states are distinguished:
    //               • timer present            -> aggro_source=runelite
    //               • UncalibratedInfobox up   -> aggro_source=uncalibrated
    //                 (RuneLite has not located the anchors yet; teleport
    //                 away once and it calibrates)
    //               • timer seen earlier this login, now culled -> expired,
    //                 aggro_source=runelite_expired, state=UNAGGRESSIVE
    //             RuneLite culls the infobox on expiry, so without that
    //             third case "no infobox" would be ambiguous between
    //             "expired" and "plugin disabled".
    //
    //             The v2.21 internal estimate is retained as a fallback for
    //             when the RuneLite plugin is off (aggro_source=internal),
    //             and can be forced with the "Use RuneLite plugin" toggle.
    //
    //         (2) GRANULAR TOGGLES. The v2.21 scene block always computed
    //             everything. It is now behind a master switch that defaults
    //             to OFF, with a sub-toggle per feature, so a VM that only
    //             flips pays nothing: with the master off the block emits a
    //             single scene_enabled=false line and makes zero client
    //             reads. Rough per-tick cost, heaviest first:
    //               hovered tile   — scans the scene plane (only enable when
    //                                actually needed)
    //               waypoints      — one projection per configured tile
    //               canvas/camera  — a handful of field reads
    //               aggro          — one InfoBox list walk
    //  2.23 — Hover and mouse coordinates now also emitted in real desktop
    //         pixels (hover_screen_x/y, mouse_screen_x/y) using the identical
    //         canvas-origin + DPI conversion the waypoints already use, so
    //         everything in this block is directly clickable and nothing
    //         downstream has to do the arithmetic. The canvas-space fields
    //         are unchanged and still emitted — they remain the useful
    //         diagnostic when a projection needs checking.
    //
    //         NOTE ON RESOLUTION: these are NOT "4K coordinates" or "1080p
    //         coordinates" needing a mode branch. canvas_dpi_scale is read
    //         live from the display's GraphicsConfiguration, so the result is
    //         already the true pixel for whatever mode the machine is in.
    //         Emitting a second scaled variant would reintroduce exactly the
    //         multiply-by-a-factor approach that measured coordinate tables
    //         exist to avoid.
    //
    //         Also adds display_w / display_h (the physical desktop
    //         resolution) so a consumer can assert its own assumed mode
    //         against what the client is actually running at, rather than
    //         trusting a config flag.
    //  2.24 — Two additions to the waypoint block, both aimed at letting the
    //         consumer act without doing any geometry of its own.
    //
    //         (1) INSCRIBED CLICK BOX. wp_<name>_click_x1..y2 is the largest
    //             axis-aligned rectangle that fits INSIDE the tile polygon.
    //             The existing x1..y2 is the polygon's BOUNDING box, which is
    //             the wrong thing to click into: a tile renders as a squashed
    //             diamond, and a diamond fills only half its bounding box, so
    //             roughly half of all uniformly sampled points would land on a
    //             neighbouring tile. The inscribed box has no such problem —
    //             every point inside it is on the tile — so a consumer can
    //             pick a plain random x,y within it and be safe.
    //
    //             Found by binary search on a scale factor, validating all
    //             four corners with Polygon.contains(). That is deliberately
    //             general rather than using the closed-form solution for a
    //             symmetric rhombus (half-width/2, half-height/2), because
    //             tiles on sloped ground project as irregular quads where the
    //             closed form does not hold. Search converges to the closed
    //             form on flat ground anyway.
    //
    //             Both boxes are kept. The bounding box still describes the
    //             tile's full screen extent; the click box describes where it
    //             is safe to click.
    //
    //         (2) BEARING FIELDS, emitted for every waypoint regardless of
    //             state — including offscreen and offscene, where they are the
    //             whole point. A tile that cannot be projected still has a
    //             known world position, so we can always answer "which way do
    //             I turn to bring it into view": wp_<name>_rel_bearing_deg is
    //             the angle from the current camera facing, negative left,
    //             positive right, 0 dead ahead. Uses the same yaw convention
    //             as compass_degrees (0-2047, 0 = north, clockwise).
    //  2.25 — Waypoint bundles and cluster areas.
    //
    //         (1) BUNDLES. Ten named sets of waypoints, each with its own
    //             enable checkbox, in a separate "Waypoint Bundles" config
    //             section. Only enabled bundles are parsed or resolved, so a
    //             disabled set costs nothing. RuneLite config items must be
    //             declared statically, hence a fixed ten slots rather than an
    //             arbitrary number. The original always-on Waypoints field is
    //             unchanged and still works alongside them.
    //
    //             Waypoint names stay exactly as written — they are NOT
    //             prefixed with the bundle name, so a consumer's key does not
    //             change when a set is reorganised. If two enabled bundles
    //             define the same name the first wins, and the collision is
    //             reported in waypoint_name_conflicts rather than hidden.
    //
    //         (2) CLUSTERS. A rectangular area of tiles resolved to ONE
    //             clickable box, written name:x1:y1-x2:y2[:plane]. The dash
    //             is what distinguishes a cluster from a plain tile, since
    //             name:x:y:plane already uses four colon-separated fields.
    //
    //             A rectangular world area does not project to a rectangle —
    //             it projects to a quadrilateral, and the naive union of the
    //             tiles' bounding boxes would again include large regions
    //             that are not on the area at all. So we collect every tile
    //             polygon's vertices, take their convex hull (which is the
    //             projected outline of the whole area), and run the same
    //             inscribed-box search used for single tiles against that
    //             hull. Every point in the resulting click box is inside the
    //             area, and the box is far larger than a single tile's.
    //
    //             The hull is taken over all tiles rather than the four
    //             corner tiles because terrain height varies per tile: a rise
    //             in the middle of the area can project outside the quad
    //             formed by its corners.
    //  2.26 — VIEWPORT CLIPPING. Fixes a real hazard in 2.24/2.25.
    //
    //         Perspective.localToCanvas() returns null only when a tile is
    //         behind the camera or outside the loaded scene — NOT when it is
    //         merely off the side of the screen. A tile past the left edge
    //         still projects to a valid canvas point with a negative X. So
    //         until now such tiles were treated as visible: they contributed
    //         vertices to a cluster hull, counted towards tiles_visible, and
    //         could produce a click box lying partly or wholly OUTSIDE the
    //         RuneLite window. A click on that box would land on the desktop
    //         or on whatever window sits beside the client.
    //
    //         Now every click box is constrained to the 3D viewport:
    //           • a tile whose polygon does not intersect the viewport is
    //             reported offscreen and contributes nothing
    //           • the inscribed-box search additionally requires all four
    //             corners to fall inside the viewport, so a partly visible
    //             tile or cluster yields a smaller box covering only the
    //             on-screen part rather than an unsafe larger one
    //           • cluster anchoring uses the centroid of the tile centres
    //             that are actually on screen, so a cluster half off the
    //             edge still anchors somewhere valid
    //
    //         Consequence for clusters: a partly visible area returns
    //         state=partial with a click box covering only the visible
    //         portion, and tiles_visible now means "on screen" rather than
    //         "projectable".
    //  2.27 — Ground item and NPC tracking, both off by default.
    //
    //         (1) GROUND ITEMS. Scans tiles within a configurable radius for
    //             items matching a filter of names and/or item IDs, and emits
    //             a click box for each plus its despawn countdown.
    //
    //             Despawn comes from TileItem.getDespawnTime(), which is a
    //             SERVER TICK number, not a duration — it is compared against
    //             Client.getTickCount() and converted at 0.6s per tick. The
    //             client only holds a meaningful despawn tick for items whose
    //             spawn it witnessed; for items already on the ground when
    //             you arrived the value can be meaningless, so anything that
    //             computes as negative or absurdly large is reported as -1
    //             rather than as a confident wrong number.
    //
    //         (2) NPCS. Matches live NPCs by ID or name and emits a click box
    //             taken from the NPC's own convex hull — the actual model
    //             clickbox, not the tile underneath — falling back to the
    //             tile polygon when the hull is unavailable. Also emits
    //             health ratio/scale, current animation and whether the NPC
    //             is interacting with something, which is what an AFK combat
    //             module needs to tell a live target from a dead one.
    //
    //         Both lists are sorted NEAREST FIRST, so index 0 is the closest
    //         match, and both are capped to bound the payload. Both reuse the
    //         same viewport clipping as waypoints, so a click box is never
    //         produced outside the visible window.
    //  2.28 — GAME OBJECT (scenery) tracking: cave entrances, doors, ladders,
    //         banks, trees, altars — anything that is part of the map rather
    //         than an item or an NPC. Third API family after items and NPCs.
    //
    //         All four scenery layers are covered: GameObject (the usual
    //         case), WallObject (doors, gates), DecorativeObject and
    //         GroundObject. Each is a TileObject, whose getClickbox() gives
    //         the true clickable shape — preferred over the tile underneath,
    //         which is the wrong shape for anything multi-tile.
    //
    //         Two traps handled:
    //
    //         • A multi-tile GameObject is returned by EVERY tile it covers,
    //           so a 3x3 cave entrance would otherwise appear nine times.
    //           Deduplicated on getHash().
    //
    //         • Varbit-morphing objects (doors open/closed, quest-state cave
    //           entrances) report a placeholder name on their base id. Where
    //           getImpostorIds() is non-null the impostor is resolved to get
    //           the name the player actually sees. Impostor results are NOT
    //           cached because they change with game state; everything else
    //           is cached by id, which is what keeps a name filter affordable
    //           over a full radius scan.
    //
    //         inscribedBox() now also tests the four edge midpoints. Object
    //         clickboxes are composites and can be non-convex, where four
    //         corners inside the shape does not guarantee the whole box is.
    //         No effect on convex shapes, so tiles and NPCs are unchanged.
    //  2.29 — LABELS AND ANCHORS on the ground item, NPC and scenery filters.
    //
    //         The problem: two entrances to the same tunnel share an object
    //         ID and a name. A plain filter matched both, and since results
    //         are ordered nearest first, index 0 flipped between them as the
    //         player moved. A consumer could only tell them apart by testing
    //         world_x/world_y itself.
    //
    //         Filter entries may now carry either or both of:
    //
    //           label=       a stable key. The entry is emitted as
    //                        <prefix>_<label>_* instead of <prefix>_<index>_*,
    //                        and is ALWAYS emitted — state=not_found when
    //                        nothing matches — so a consumer can distinguish
    //                        "no match right now" from "misconfigured".
    //
    //           @x:y[:plane] an anchor. Only matches within
    //                        objectAnchorTolerance tiles of that position.
    //                        Tolerance exists because a multi-tile object
    //                        reports its base tile, which is not necessarily
    //                        the tile you would aim at.
    //
    //         So the two tunnel mouths become:
    //             tunnel_in=Tunnel@2437:9161
    //             tunnel_out=Tunnel@2451:9170
    //         and the consumer reads go_tunnel_in_click_x1 forever, with no
    //         disambiguation logic and no dependence on which is nearer.
    //
    //         Unlabelled entries behave exactly as in 2.28 — pooled, sorted
    //         nearest first, emitted by index. Both forms can be mixed.
    //  2.30 — WILDCARD FILTER "*" plus lazy name resolution.
    //
    //         "*" matches any named entity. On its own it is a discovery
    //         tool: point it at an area and read back the ids, names and
    //         actions of everything nearby, instead of guessing ids from a
    //         wiki that may list an impostor rather than the base object.
    //
    //         Anchored, it becomes something better — "tell me what is at
    //         this tile right now". That is the right shape for mining
    //         rocks. A depleted rock is a DIFFERENT object id from a live
    //         one, so an id filter simply stops matching when the rock is
    //         mined out, which cannot distinguish "depleted" from "I typed
    //         the wrong id". An anchored wildcard always reports whichever
    //         object currently occupies the tile, and its actions say which
    //         state it is in: a live rock offers Mine, a depleted one does
    //         not. That works for every ore type without knowing either id.
    //
    //             iron_a=*@2437:9161
    //             iron_b=*@2438:9161
    //         then test whether go_iron_a_actions contains Mine.
    //
    //         Wildcards deliberately ignore unnamed objects — scenery is
    //         full of nameless decorative pieces that would swamp the output.
    //
    //         LAZY NAMES: matching now tries ids and anchors first and only
    //         resolves a name when a name-based filter could still match at
    //         that position. An anchored filter therefore costs almost
    //         nothing over a full radius scan, since position rejects the
    //         overwhelming majority of candidates before any composition
    //         lookup happens. This matters because a wildcard would
    //         otherwise force a name lookup on every object in range.
    //  2.31 — ACTION FILTERS for scenery: #Mine, #Chop-down, #Enter, #Bank.
    //
    //         Matches any object offering that right-click action, which is
    //         the natural way to ask for "the nearest thing I can mine"
    //         without knowing a single object id.
    //
    //         This is what makes rock rotation work. A depleted rock is a
    //         different object id from a live one AND loses its Mine action,
    //         so #Mine matches only live rocks. Results are already ordered
    //         nearest first and a labelled filter takes its nearest match, so
    //             rock=#Mine
    //         resolves to the closest live rock, and the moment that one is
    //         mined out it stops matching and the label moves to the next
    //         closest by itself. No id list, no per-rock anchors, no
    //         bookkeeping on the consumer side.
    //
    //         Works for any gatherable on the same principle — #Chop-down
    //         for trees, #Cast-on, #Enter, #Climb-down for traversal.
    //
    //         Scenery only. NPCs and ground items have fixed action sets
    //         where this buys nothing, so their filters ignore #.
    //
    //         Name and actions now come from ONE composition lookup and are
    //         cached together, so adding action matching costs no extra
    //         lookups over 2.30 and removes one per emitted result.
    //  2.32 — BUG FIX plus two devtools-style additions.
    //
    //         (1) ACTION FILTERS WERE BROKEN. The filter's action was
    //             lowercased at parse time but the object's action list was
    //             built from getActions() with its original case, so the
    //             comparison was "Mine".equals("mine") and #Mine could never
    //             match anything. Now compared case-insensitively. The output
    //             keeps original case for readability.
    //
    //         (2) LOADING LINES (load_*). The scene reloads when the player
    //             crosses scene coordinate 16 or 88, which is what RuneLite's
    //             devtools "Loading lines" draws. Emits all four boundaries in
    //             world coordinates, the distance to each, and a click box on
    //             the nearest one — useful because a scene reload invalidates
    //             every cached screen coordinate, so knowing one is coming is
    //             worth more than reacting after the fact.
    //
    //         (3) MOVEMENT FLAGS (move_*). Raw collision data from
    //             WorldView.getCollisionMaps(), which is the same source
    //             devtools' "Valid movement" overlay uses. For each of the
    //             eight directions around the player: whether it is walkable,
    //             its world coordinate and its click box. Plus the raw flag
    //             int for the player's tile and the hovered tile, so anything
    //             not covered by the walkable booleans can still be decoded
    //             consumer-side.
    //  2.33 — SHORTEST PATH INTEGRATION. Drives the Shortest Path plugin
    //         programmatically and reads the route it produces back out as
    //         clickable screen pixels.
    //
    //         Set a destination with a plain HTTP call:
    //             GET /path?x=2437&y=9161&plane=0
    //             GET /path?clear=1
    //         which is better than a keybind — the consumer already speaks
    //         HTTP to this plugin, so no key handling or focus juggling.
    //
    //         The request is queued and executed in onGameTick, never in the
    //         HTTP handler, because pathfinding touches client state.
    //
    //         Everything is reflective and fails soft: Shortest Path is a
    //         plugin-hub plugin that may not be installed, and its internals
    //         may change. path_plugin_found says which. Nothing else in this
    //         plugin depends on it.
    //
    //         Entry points used, all verified against the plugin source:
    //           ShortestPathPlugin.restartPathfinding(int, Set<Integer>)  public
    //           Pathfinder.getPath() -> List<PathStep>                    public
    //           PathStep.getPackedPosition()                              lombok
    //           WorldPointUtil.packWorldPoint / unpackWorldX / Y / Plane  public
    //         Only the pathfinder field itself needs setAccessible.
    //
    //         Coordinates there are PACKED INTS, not WorldPoints, so all
    //         conversion goes through WorldPointUtil rather than assuming a
    //         bit layout that could change.
    //
    //         The emitted step is chosen from the LAST QUARTER of the
    //         currently visible run of the path — furthest progress per click
    //         while staying on screen — and re-randomised within that quarter
    //         each tick so repeated walks do not trace identical pixels.
    //  2.34 — FAIR ALLOCATION between filter entries, plus label counts.
    //
    //         (1) ROUND ROBIN. Until now every unlabelled filter entry shared
    //             one pool sorted globally by distance and capped by
    //             objectMaxResults. So "4483, Coal rocks" returned six coal
    //             rocks and no bank chest: the near rocks filled the cap and
    //             the chest, being further away, never got a slot. Each entry
    //             now gets its nearest match before any entry gets a second,
    //             and so on until the cap is reached. Every filter entry is
    //             represented whenever it matches anything at all, regardless
    //             of how far away it is.
    //
    //             Within an entry the order is still nearest first, and the
    //             overall cap is unchanged.
    //
    //         (2) LABEL COUNTS. A label took only the single nearest match,
    //             which is right for a bank chest and wrong for a rock field.
    //             Write label:N to ask for up to N:
    //
    //                 chest=4483            -> go_chest_*        (as before)
    //                 coal:3=Coal rocks     -> go_coal_count=3
    //                                          go_coal_0_*
    //                                          go_coal_1_*
    //                                          go_coal_2_*
    //
    //             Labelled entries are still exempt from objectMaxResults, so
    //             a counted label always returns its full quota. Slots with
    //             no match report state=not_found rather than vanishing, so
    //             the key set stays stable as rocks deplete and respawn.
    //
    //         Filter entries are now carried through as objects rather than
    //         as their label string, so results can be attributed back to the
    //         entry that matched them. That is what makes both of the above
    //         possible.
    //  2.35 — Search radius cap raised from 30 to 52 tiles, which is the
    //         half-width of the loaded scene and therefore as far as anything
    //         can be found at all. A bank chest 20-plus tiles away was simply
    //         outside the old cap. Cost grows with the square of the radius,
    //         so 52 is about twelve times the work of 15 - raise it only as
    //         far as needed. An @x:y anchor still finds a match at any
    //         distance without touching this, because the anchor test rejects
    //         on position before any lookup happens.
    //  2.36 — REMOTE CONFIGURATION over HTTP. Filters and toggles can now be
    //         changed by an external script without touching the RuneLite
    //         settings panel, so one running client can be repointed from
    //         coal to iron, or from mining to banking, mid-session.
    //
    //             GET /filter                          read every value back
    //             GET /filter?scenery=Coal%20rocks     set the scenery filter
    //             GET /filter?npcs=Banker&items=Coal
    //             GET /filter?scenery=*&radius=30      several at once
    //             GET /filter?sceneryon=1&hoveron=0    flip toggles
    //
    //         Keys are WHITELISTED rather than exposing setConfiguration
    //         generally: a typo can then only be rejected, never used to
    //         write some unrelated RuneLite setting. Unknown keys come back
    //         named in the response instead of failing silently.
    //
    //         Values are URL-decoded, so spaces and commas survive —
    //         "Coal%20rocks" and "iron%3DIron%20rocks%2Ccoal%3ACoal%20rocks"
    //         both arrive intact.
    //
    //         Writes are QUEUED and applied on the client thread in
    //         onGameTick, the same discipline as /path, so an HTTP thread
    //         never touches ConfigManager directly.
    //
    //         NOTE: these are real config writes and PERSIST to the RuneLite
    //         profile, exactly as if typed into the panel. They survive a
    //         restart, so a script that changes a filter owns setting it back.
    //  2.37 — RUNITE ROCK TRACKING and WORLD HOPPING.
    //
    //         (1) runite_* mirrors the Runite Rocks plugin's world map into
    //             the output: every rock it has seen, on every world visited,
    //             with availability and respawn countdown. Read by reflection
    //             through public Lombok getters —
    //                 RuniteRocksPlugin.getWorldMap()
    //                 WorldTracker.getWorld() / getRuniteRocks()
    //                 RuniteRock.isAvailable() / getRespawnTime() /
    //                             getLastSeenAt() / hasWitnessedDepletion()
    //                 Rock.getName() / getLocation() / getWorldPoint()
    //             so nothing needs setAccessible and nothing breaks if it is
    //             absent. runite_plugin_found says which.
    //
    //             Entries are sorted MOST USEFUL FIRST: available rocks
    //             before pending ones, then by soonest respawn. So runite_0
    //             is what to act on, and runite_best_world is the world to
    //             hop to.
    //
    //             hasWitnessedDepletion is surfaced as _accurate. A rock we
    //             never saw deplete has a respawn time inferred from when it
    //             was first seen missing, which can be up to a full cycle
    //             early. Treat inaccurate entries as a hint, not a schedule.
    //
    //         (2) GET /hop?world=100 hops worlds. Implemented natively via
    //             WorldService and client.hopToWorld rather than by calling
    //             into Runite Rocks, so hopping works whether or not that
    //             plugin is installed.
    //
    //             Hopping is a two-stage dance: the world switcher has to be
    //             open before hopToWorld takes effect. The request is queued,
    //             openWorldHopper() is called, and hopToWorld is retried for
    //             a few ticks until it lands. Deliberately no widget lookup —
    //             the retry loop is robust across interface id changes.
    //  2.38 — PLAYER ACTIVITY (player_act_*). What the local player is doing
    //         right now: animation, how long it has been running, whether
    //         they are moving, and what they are interacting with.
    //
    //         There is no "I am mining" flag in the client — skills are
    //         identified by ANIMATION ID, and the id differs per pickaxe, per
    //         axe, per weapon. So this deliberately does NOT ship a lookup
    //         table of animation ids to skill names. Such a table is large,
    //         incomplete, and silently mislabels when Jagex changes an id —
    //         a wrong label is worse than a raw number. Read
    //         player_act_animation while performing the action, note the id,
    //         and match on it consumer-side. Same discovery workflow as "*"
    //         for object ids.
    //
    //         The genuinely useful derived signals are timing based and do
    //         not need to know which skill it is:
    //
    //           player_act_busy            an animation is running now
    //           player_act_anim_seconds    how long the CURRENT animation has
    //                                      been running — rising means still
    //                                      working, resetting means the action
    //                                      restarted
    //           player_act_idle_seconds    how long since ANY animation. This
    //                                      is the "rock depleted / stopped
    //                                      chopping" signal, and it is skill
    //                                      agnostic
    //           player_act_last_animation  survives brief idle gaps, so a
    //                                      one-tick pause between swings does
    //                                      not read as "stopped"
    //
    //         Note the existing player_idle_seconds field elsewhere in the
    //         payload is INPUT idleness (Copilot's own metric), which is a
    //         different thing from animation idleness.
    //  2.39 — PER-ENTRY SEARCH RADIUS.  name~R  sets the radius for one
    //         filter entry, overriding the global setting:
    //
    //             coal:3=Coal rocks~8, chest=4483~45
    //
    //         so nearby ore is not confused with ore across the cave, while a
    //         bank chest is still found at forty-plus tiles. Applies to
    //         scenery, ground items and NPCs alike.
    //
    //         52 remains the hard ceiling everywhere: it is the half-width of
    //         the loaded scene, so nothing exists beyond it to find.
    //
    //         HOW THE COST WORKS, since it is not obvious. The tile sweep runs
    //         ONCE at the largest radius any entry asks for — a 45 tile entry
    //         means a 45 tile sweep regardless of what else is configured. A
    //         per-entry radius therefore buys correctness rather than speed.
    //         What it does save is lookups: beyond an entry's radius that
    //         entry stops being a candidate, so out past the ore radius only
    //         the chest filter can still match and most objects out there
    //         never have their name resolved at all.
    //  2.40 — AGILITY INTEGRATION (agility_*). Mirrors RuneLite's own Agility
    //         plugin: the course obstacles it is currently highlighting, the
    //         marks of grace it is tracking, traps, and the Werewolf stick —
    //         each as a click box in desktop pixels.
    //
    //         Read through public Lombok getters:
    //             AgilityPlugin.getObstacles()      Map<TileObject, Obstacle>
    //             AgilityPlugin.getMarksOfGrace()   List<Tile>
    //             AgilityPlugin.getAgilityLevel()   int
    //             AgilityPlugin.getSession()        AgilitySession
    //         getStickTile() is package-private so that one needs
    //         setAccessible; everything else does not. Fails soft throughout
    //         via agility_plugin_found.
    //
    //         Obstacles come from the plugin's own curated course data, so
    //         this is the real obstacle set rather than a guess from object
    //         names — no id lists to maintain consumer-side.
    //
    //         ORDERING, and the honest limitation: the Agility plugin does
    //         NOT expose course sequence. It highlights every obstacle
    //         currently in view and nothing more. Entries are therefore
    //         sorted NEAREST FIRST, which on a rooftop course is the same
    //         answer in practice because only one obstacle is ever in range
    //         at a time. agility_obstacle_0 is the one to click. On courses
    //         where two are reachable at once that assumption breaks, and the
    //         consumer should match on world coordinates instead.
    //
    //         Traps are flagged rather than separated, by testing the id
    //         against Obstacles.TRAP_OBSTACLE_IDS. Marks of grace are also
    //         findable through the ordinary gi_ ground item filter; this
    //         route additionally carries the plugin's own tracking, which
    //         remembers marks it has seen.
    //  2.41 — ORDERED AGILITY COURSE with progression tracking.
    //
    //         V2.40 sorted obstacles nearest first, which picks the one you
    //         just COMPLETED whenever it is still in view. RuneLite's Agility
    //         plugin has no course sequence to borrow, so the order is
    //         supplied in config as an ordered list of start tiles:
    //
    //             agilityCourseOrder = 2484:3437, 2477:3420, 2474:3401, ...
    //
    //         Each entry becomes agility_step_N_* with a stable index, so a
    //         consumer can always ask for a specific obstacle by number.
    //
    //         PROGRESSION RULE, and why it is shaped this way. Let B be the
    //         nearest configured step that is currently resolvable:
    //
    //           B >= progress            you have moved on. progress = B.
    //           progress - B == 1        the step just completed is still in
    //                                    view behind you. IGNORED — this is
    //                                    exactly the case that broke V2.40.
    //           progress - B >= 2        you are well behind where you were,
    //                                    which means a fall or a restart.
    //                                    progress = B.
    //
    //         So finishing a lap or falling off resets by itself, without
    //         needing to detect damage or a plane change, both of which vary
    //         by course. The single-step-back exclusion is what stops the
    //         completed obstacle being re-selected.
    //
    //         agility_next_index is the recommendation and agility_next_* is
    //         that step's click box. GET /agility?reset=1 forces progress
    //         back to zero, and /agility?next=N sets it explicitly, for when
    //         the consumer knows better than the heuristic.
    //
    //         Steps are matched to live obstacles by world position within
    //         the anchor tolerance; a step with no live obstacle still
    //         resolves as a plain tile, so it never simply vanishes.
    //  2.42 — RECTANGULAR BOUNDS on a filter entry:
    //
    //             coal=Coal rocks@2437:9161-2450:9174
    //
    //         Only matches inside that rectangle. This is the answer to ore
    //         being picked up through a wall: a radius is a circle and cannot
    //         express "this side of the wall", so widening it to reach the
    //         far rocks in your own area inevitably reached the ones next
    //         door too. A rectangle can, and the radius then stops mattering.
    //
    //         Same x1:y1-x2:y2 form the waypoint clusters already use, and it
    //         is the natural generalisation of the @x:y anchor — a point
    //         anchor is just a one-tile box. Corners may be given in any
    //         order, and an optional trailing plane restricts it further:
    //             @2437:9161-2450:9174:0
    //
    //         The sweep radius is raised automatically to whatever reaches
    //         the far corner of the box, so a bounded entry does not also
    //         need ~R. Where both are given the box wins, since it is the
    //         more specific statement.
    //
    //         Works on scenery, ground items and NPCs.
    //  2.43 — Three additions.
    //
    //         (1) ROOFTOP AGILITY IMPROVED integration (rooftop_*). That
    //             plugin carries what RuneLite's own Agility plugin lacks:
    //             real course sequence per course, branching next-obstacle
    //             ids, level gating, and which obstacle must NOT be used yet
    //             because a Mark of grace is still on the ground behind it.
    //             So rooftop_next_0_* is an authoritative answer rather than
    //             the nearest-first guess of V2.40 or the hand-written order
    //             of V2.41. Both of those remain as fallbacks.
    //
    //             Read through public methods; only the private
    //             coursesManager field needs setAccessible.
    //
    //         (2) VITALS (vit_*). Hitpoints, prayer, run energy and special
    //             attack, none of which were exposed before.
    //
    //             Special attack is VarPlayer 300, stored as PERCENT x10, so
    //             1000 means 100%. It is divided here so vit_spec_percent
    //             reads 0-100. Run energy is normalised too: newer clients
    //             report 0-10000 and older ones 0-100, so the raw value is
    //             emitted alongside a percent derived from whichever scale is
    //             in use rather than assuming one.
    //
    //         (3) WIDGET COORDINATES (wg_*). A configurable list of
    //             interface widgets resolved to desktop pixels:
    //
    //                 spec=160:35, prayer=160:31, style2=593:5
    //
    //             Deliberately generic rather than a hardcoded set of orb
    //             ids. Widget ids move between RuneLite versions, and a
    //             shipped list would rot silently; a list you capture with
    //             RuneLite's own Widget Inspector cannot. Same discovery
    //             principle as "*" for objects and animation ids for skills.
    //  2.44 — Widget STATE fields: sprite id, opacity, item id and quantity.
    //
    //         Bounds alone say where a widget is, not what it is showing. The
    //         sprite id is the game's own state flag and is often the
    //         cleanest readiness test available — the special attack orb
    //         indicator carries sprite 1607 when a spec can be used and 1064
    //         when it cannot, with opacity moving 25 -> 50 alongside. The
    //         same trick reads quick prayer on/off, which combat style is
    //         selected, run toggled, and so on, without needing a varbit for
    //         each.
    //
    //         itemId and itemQuantity are emitted too, so an inventory or
    //         equipment slot widget reports its contents as well as its box.
    //  2.45 — EASY BLAST FURNACE integration (bf_*). Mirrors that plugin's
    //         current instruction as clickable pixels, so a consumer follows
    //         the same steps a human would read off its overlay.
    //
    //         MethodHandler.getSteps() returns MethodStep[] — usually one
    //         step, sometimes several alternatives — each a subclass telling
    //         you WHAT to click:
    //             ItemStep   getItemIds()        an inventory item
    //             ObjectStep getObjectId()       a game object
    //             WidgetStep getPackedWidgetId() an interface component
    //             TileStep   getWorldPoint()     a tile to walk to
    //         All four are resolved here to the same click box shape, so the
    //         consumer does not branch on type unless it wants to.
    //
    //         Type is reported as bf_step_N_type = item|object|widget|tile,
    //         with bf_step_N_tooltip carrying that plugin's own instruction
    //         text ("Withdraw coal", "Click the conveyor belt") — which is
    //         both the most readable field and the most stable, since it does
    //         not depend on ids that may change.
    //
    //         Object steps resolve through the plugin's ObjectManager, which
    //         caches the conveyor belt, dispenser and bank chest as they
    //         spawn, so they work even when the object is off screen. Widget
    //         ids arrive PACKED (group << 16 | child) and are unpacked here.
    //         Item steps are located by scanning inventory and bank widget
    //         containers for a matching item id.
    //
    //         Reflection throughout, everything optional, reported by
    //         bf_plugin_found. The private methodHandler and objectManager
    //         fields need setAccessible; the rest are public Lombok getters.
    //  2.46 — BLAST FURNACE GAME STATE alongside the V2.45 step mirror:
    //         coffer, furnace contents, dispenser state and foreman timer.
    //
    //         Read straight from VARBITS rather than from RuneLite's Blast
    //         Furnace plugin, so none of it depends on that plugin being
    //         enabled — and there is nothing to reflect into, since the
    //         varbits are the same source it reads itself. Ids taken from
    //         VarbitID and listed in the table below so they can be checked.
    //
    //         Coffer time remaining uses the same 72,000 gp/hour figure as
    //         RuneLite's coffer overlay, so bf_coffer_seconds matches what
    //         the overlay displays.
    //
    //         bf_dispenser_state is BLAST_FURNACE_BARS_HOT:
    //             0 nothing waiting, 1 ore still cooking (do NOT put more on
    //             the belt yet), 2 bars ready but HOT — ice gloves needed,
    //             3 bars cooled and safe to take bare handed.
    //         bf_bars_ready and bf_needs_ice_gloves derive from it so a
    //         consumer does not have to remember the numbering.
    //
    //         The foreman fee is required under Smithing 60 and lasts ten
    //         minutes. RuneLite tracks it with a ForemanTimer infobox, which
    //         is read here the same way the aggression timer is — matched by
    //         class simple name, end instant from the public Timer getter.
    //         bf_foreman_needed says whether the account is even affected.
    //
    //         Contents are emitted only for non-zero entries, so the block
    //         stays small: an empty furnace adds two lines, not twenty.
    //  2.47 — RUNE COUNTING and REMAINING CASTS (rune_*).
    //
    //         NOT a reflection into the Remaining Casts plugin. Its source
    //         could not be located to verify method names, and guessing at
    //         them would produce code that silently returns nothing. This
    //         computes the same answer from the game state directly, so it
    //         needs no third-party plugin at all.
    //
    //         Three sources are summed per rune type:
    //           inventory     ordinary item counts
    //           rune pouch    varbits 29/1622/1623 (type) and 1624/1625/1626
    //                         (quantity). Divine pouch's fourth slot is read
    //                         too where the varbits exist.
    //           equipment     a staff granting unlimited runes reports
    //                         rune_<type>_unlimited=true and a count of
    //                         999999, so a consumer dividing by a
    //                         requirement gets a sensible large number
    //                         rather than needing a special case.
    //
    //         COMBINATION RUNES are counted toward BOTH their elements, so
    //         lava runes add to both fire and earth. That matches how the
    //         game spends them, but note the two totals are not independent:
    //         a spell needing both fire AND earth cannot use one lava rune
    //         twice. Where that matters, rune_<type>_pure gives the count
    //         excluding combination runes.
    //
    //         SPELL REQUIREMENTS ARE NOT SHIPPED. A table of every spell's
    //         runes would be large, would rot as spells change, and would
    //         silently mislabel when it did. Instead configure the spell you
    //         are actually casting:
    //             cast=fire:5,air:4
    //         and rune_cast_remaining is the number of casts available, the
    //         limiting rune named in rune_cast_limiter.
    //  2.48 — Four additions.
    //
    //         (1) BANK FILTER (bank_*). A named list of items to report
    //             quantities for, rather than dumping the whole bank:
    //                 logs=Logs, air=Air rune, 995
    //             Quantities come from the BANK item container, which the
    //             client keeps populated after the bank has been opened once
    //             this session — so counts remain readable while away from a
    //             bank, with bank_stale saying whether the bank is open now.
    //
    //         (2) SHORTEST PATH TRANSPORTS (path_transport_*). The reason a
    //             path step sometimes sits on the tile you are stood on is
    //             that the step is a TELEPORT, not a walk. The plugin knows
    //             this and renders it as text; that text is now exposed.
    //             transportsForEdge(step, next) is public and returns the
    //             candidate transports for the current edge, each with a
    //             display info string such as the jewellery box letter to
    //             press. Parsed into item name and key where a trailing
    //             letter or digit is present, so a consumer does not have to
    //             pattern-match the sentence itself.
    //
    //         (3) INCOMING ATTACK STYLE (att_*). Not the projectile-override
    //             plugin, which only recolours existing projectiles and
    //             cannot classify them. Instead, projectiles aimed at the
    //             local player are captured as they spawn: a projectile at
    //             all means ranged or magic, and its id distinguishes which
    //             once you have noted it. An attacker in range with no
    //             projectile is melee. Style is reported as a best guess with
    //             att_confidence, never as a certainty, because the client
    //             does not label attack styles.
    //
    //         (4) ACTIVE PRAYERS (pray_*). Straight from Client.isPrayerActive
    //             over the Prayer enum, so overheads and boosts are listed by
    //             name with no varbit table needed here.
    //  2.49 — SAILING integration (sail_*), reading the Sailing plugin's own
    //         boat model rather than hardcoding object ids.
    //
    //         That plugin's Boat class is @Data annotated, so hull, sailMast,
    //         helm, cargoHold and the salvagingHooks set are all reachable
    //         through public getters, along with getCargoCapacity(),
    //         getHullTier(), getSizeClass() and getSalvagingHookTiers().
    //         BoatTracker.getBoat() is public and returns the boat the local
    //         player is currently aboard.
    //
    //         DELIBERATELY NO HARDCODED SAILING OBJECT IDS. The constants the
    //         Sailing plugin uses for the crystal extractor, shipwrecks and
    //         hooks (SAILING_CRYSTAL_EXTRACTOR_ACTIVATED,
    //         SAILING_SMALL_SHIPWRECK_STUMP and so on) do not exist in the
    //         RuneLite API this plugin builds against — they arrive with a
    //         newer client. Inventing them would produce silent mismatches.
    //         Facilities come from the boat model instead, and anything not
    //         in that model is reachable through the ordinary go_ scenery
    //         filter, where the "*" wildcard reveals the real ids.
    //
    //         CREW OCCUPANCY. Each salvaging hook reports whether a player or
    //         NPC is standing on or beside it, which is the "is the left hook
    //         taken" question. Occupancy is by proximity to the facility's
    //         tile, so a crewmate walking past momentarily reads as occupied;
    //         sail_hook_N_occupant_dist lets a consumer be stricter.
    //
    //         CRYSTAL EXTRACTOR AND SALVAGE STATE both work the way live and
    //         depleted rocks do: activated and deactivated are DIFFERENT
    //         OBJECT IDS, as are a shipwreck and its stump. So an anchored
    //         wildcard in the scenery filter already answers "is it ready"
    //         and "is the salvage up or down" without any new field —
    //         extractor=*@x:y then watch go_extractor_id change.
    //  2.50 — CARGO HOLD FULLNESS. V2.49 reported capacity but not the
    //         current count, on the grounds that CargoHoldTracker keeps it in
    //         a private map. That was over-cautious: the plugin renders the
    //         figure as an overlay, so it is computed, and its private
    //         usedCapacity() / maxCapacity() methods are reachable with
    //         setAccessible.
    //
    //         Calling those is better than reimplementing them, because they
    //         already handle the parts that are easy to get wrong — per-boat
    //         slots keyed off SAILING_LAST_PERSONAL_BOAT_BOARDED, stackable
    //         versus unstackable items, and a config-persisted cache that
    //         survives being away from the boat.
    //
    //         sail_cargo_used is -1 when the plugin itself does not know,
    //         which is exactly when its overlay shows "???" — that is not an
    //         error, it means the hold has not been observed yet this
    //         session. sail_cargo_percent is only computed when both numbers
    //         are known.
    //  2.51 — Build fix: onProjectileMoved carried two @Subscribe
    //         annotations. The V2.48 patch inserted the new subscriber above
    //         onGameTick without accounting for the @Subscribe already
    //         sitting there, leaving both stacked on the inserted method.
    //  2.52 — SAILING LINK NEVER ESTABLISHED. sail_plugin_found was false
    //         even sat on a boat with the Sailing plugin running. Not a
    //         moved package, as the message first suggested — an ACCESS
    //         problem:
    //           "cannot access a member of class
    //            com.google.inject.internal.InjectorImpl with modifiers
    //            public"
    //
    //         getInstance was being looked up on injector.getClass(), which
    //         is Guice's internal InjectorImpl. That class is not accessible
    //         from this package, so although the method itself is public,
    //         invoking it threw. The fix is to take the method from the
    //         field's DECLARED type — the public com.google.inject.Injector
    //         interface — which is both accessible and immune to Guice
    //         swapping its implementation class.
    //
    //         Worth remembering generally: a public method on a
    //         package-private implementation class is not callable by
    //         reflection. Always reflect against the interface.
    //
    //         Adds sail_link_error, because sail_plugin_found=false on its
    //         own is a dead end — the reason existed only in the client log,
    //         so diagnosing this at all meant going and finding that log.
    //  2.53 — SCENE SCANS USED THE WRONG WORLD VIEW ABOARD A BOAT.
    //         Sailing puts the boat in its own WorldView. Everything here
    //         went through client.getTopLevelWorldView(), which aboard a
    //         boat still describes the MAINLAND: base 2416,2120 reported
    //         while the player stood at 15555,4423. Every scene scan -
    //         scenery, npcs, ground items - swept the wrong arrays, so a
    //         correctly written filter matched nothing and go_count was 0.
    //
    //         The sailing hooks appeared anyway, which is what made this
    //         confusing: those come from the Sailing plugin's own boat
    //         model rather than from a scene scan, so they were right
    //         while everything scanned was empty.
    //
    //         Now takes the LOCAL PLAYER's world view, falling back to the
    //         top level one. scene_wv_source says which was used, because
    //         "base nowhere near the player" is the symptom and there was
    //         nothing naming the cause.
    //  2.55 — ROOFTOP OBSTACLE REPORTED not_loaded WHILE IN PLAIN SIGHT.
    //         emitRooftopObstacle only ever resolved a box when the
    //         Rooftop plugin's getTileObject() returned a TileObject. The
    //         world-point fallback existed but sat INSIDE that branch, so
    //         an obstacle whose tile object was empty reported
    //         "not_loaded" with no box, even though its location was
    //         known all along in the obstacle's own `locations` field.
    //
    //         Observed at the Pollnivneach course start: rooftop_next_0
    //         not_loaded, count 1, plugin found, while this plugin's own
    //         agility_obstacle_0 (the same Basket, id 14935) reported
    //         state=ok at 5 tiles with a click point. One feed usable,
    //         the other not, for the same object on the same tick.
    //
    //         The fallback now runs whenever the clickbox route produced
    //         no box, not only when a TileObject happened to exist.
    //  2.56 — MARKS OF GRACE NOW NAME THE OBSTACLE THEY SIT BESIDE.
    //         agility_mark_N_near_obstacle_id / _slot / _dist. Answers
    //         "is this mark on my roof or the next one" without the
    //         caller cross-referencing two tables by eye.
    //
    //         Matched against agility_obstacle_* rather than the Rooftop
    //         feed, because those entries carry a real WorldPoint.
    //         The match includes PLANE: chebyshev is 2D, so without it a
    //         mark on a roof binds to whatever is directly below it.
    //
    //         The ID is the durable half. The slot is a distance rank
    //         that reshuffles as the player moves, so it is for reading,
    //         not for identity - a caller wanting a course position maps
    //         the id through its own configured order.
    //  2.57 — THE RUNNING VERSION IS NOW VISIBLE IN THE CLIENT.
    //         plugin_output_version has only ever been readable by
    //         fetching :8081/state, which is no help at all when the
    //         question is "did my rebuild actually pick up the change".
    //         Rebuilding and having no way to tell is how an already
    //         fixed bug gets hunted twice.
    //
    //         The side panel header now reads "GE Visual Aid v2.57" and
    //         the sidebar icon tooltip matches, both from the same
    //         constant, so they cannot drift from what is running.
    //         startUp() also logs it, which is the fastest check when
    //         running from IntelliJ or gradlew where the console is
    //         already in front of you.
    //  2.58 — AGILITY OBSTACLE LIST WAS CAPPED AT 8, NEAREST FIRST.
    //         A rooftop course has nine obstacles or more. The list is
    //         sorted nearest first and then truncated, so the entry
    //         dropped was always the one furthest away - which is the
    //         one being walked towards. Pollnivneach (nine obstacles,
    //         14935..14945) could therefore never publish the whole
    //         course, and the caller stalled for twelve minutes on a
    //         roof reporting "step 8 not in view" with the obstacle in
    //         plain sight in front of it.
    //
    //         Raised to 24. This list comes from the Agility plugin's
    //         own scene map rather than a radius search, so it is
    //         bounded by the course itself and cannot run away.
    //
    //         The general trap, already recorded for entity filters:
    //         one distance-sorted pool plus a cap means near things
    //         crowd out far ones, and "far" is usually "next".
    //  2.59 — MULTI-TILE ROOFTOP OBSTACLES RESOLVE ON ANY OF THEIR TILES.
    //         Verified against the Rooftop Agility Improved source
    //         (v0.6.2) rather than inferred: an Obstacle carries a LIST
    //         of world points and several are multi-tile - Pollnivneach
    //         14944 is {3359,2996},{3360,2996},{3361,2996}. We resolved
    //         locations.get(0) and nothing else, so one corner off
    //         screen or behind scenery reported the whole obstacle
    //         offscreen while two good tiles sat in plain view.
    //
    //         Now: distance and bearing come from the NEAREST location,
    //         and the box search walks every location nearest-first and
    //         takes the first that resolves.
    //
    //         Also confirmed correct against that source, so nobody
    //         re-derives it: getNextObstacles (plural), getCurrentObstacle,
    //         isDoingObstacle, id, obstacles on Course; id, locations,
    //         minLevel, maxLevel, getTileObject on Obstacle; getCourse,
    //         getMarksOfGraces, isStoppingObstacle(int) on CoursesManager,
    //         reached through the private `coursesManager` field. Every
    //         name this plugin reflects exists and matches.
    //
    //         Two behaviours of theirs that look like faults and are not:
    //         getNextObstacles returns EMPTY at the last obstacle of a
    //         lap, which is why rooftop_next_count goes to 0 at the end
    //         of every lap; and with no current obstacle it returns
    //         obstacles[0], so a fresh course correctly reports step 1.
    //         isStoppingObstacle is additionally gated on their own
    //         "mark_of_grace_stop" config option, which defaults on.
    //  2.60 — CONFIG PANEL SPLIT INTO SECTIONS THAT MEAN SOMETHING.
    //         "Scene & Tiles" had become a 24-item dumping ground -
    //         camera geometry, agility, Blast Furnace, runes, bank,
    //         prayers, widgets and NPC aggression in one flat list -
    //         so finding a setting meant reading all of it. Split into
    //         Scene & Tiles (master switch plus geometry), Movement &
    //         Pathing, Skilling, Magic & Runes, Player & Combat, Bank,
    //         and Interface & Widgets.
    //
    //         Every keyName is unchanged, so no saved setting is lost -
    //         only where it appears in the panel moves.
    //
    //         The two agility entries are renamed and rewritten, because
    //         "Agility course order" read as the place to set the course
    //         order when Rooftop Agility Improved makes it unnecessary.
    //         It is now "Agility course order (fallback only)" and says
    //         to leave it empty when that plugin is installed.
    //  2.61 — THE CLICK BOX CAME FROM THE TILE THE PLAYER STOOD ON.
    //         Field report: with the Rooftop feed finally driving, the
    //         script reached step 3 and then clicked the player's own
    //         coordinates over and over.
    //
    //         Cause, read from the Rooftop source: an Obstacle's
    //         `locations` are the tiles the PLAYER STANDS ON to use it,
    //         not the obstacle object's tile - their isNearNextObstacle()
    //         checks player.distanceTo(location) <= 1 to decide the
    //         obstacle has been started. V2.55 started resolving those
    //         into a click box when getTileObject() was empty, and V2.59
    //         made it reliably wrong by choosing the NEAREST of them:
    //         standing on the start tile, the nearest is the ground under
    //         your own feet. Clicking there does nothing, forever.
    //
    //         Box sources are now, in order: the Rooftop plugin's own
    //         TileObject; then the same obstacle ID taken from RuneLite's
    //         Agility plugin list, which is a real scene object with a
    //         real clickbox and is what V2.55 should have reached for.
    //         If neither has it there is NO box and the caller turns or
    //         walks. `locations` is used for distance and bearing only.
    //
    //         New field rooftop_*_box_source: rooftop_object,
    //         agility_plugin or none. A wrong click is now traceable to
    //         which feed produced the target.
    //  2.71 - AN ENTITY SET CAN CARRY ITS OWN WAYPOINTS.
    //         Josh: "can we not move these custom waypoint bundles into
    //         the entity sets. so i dont have a blast furnace entity set
    //         and blast furnace waypoints?"
    //
    //         Right: an activity is one thing, and having its scenery in
    //         a set while its positioning lives in a separately-toggled
    //         bundle means two switches that must agree. Each set slot
    //         gains a Waypoints field, merged into the same parse as the
    //         always-on list and the enabled bundles.
    //
    //         THE BUNDLES ARE UNTOUCHED and still work. This is another
    //         source, not a replacement, so nothing anyone has already
    //         configured moves or breaks. A name defined in both still
    //         resolves first-wins with the collision reported in
    //         waypoint_name_conflicts, exactly as 2.25 established.
    //
    //         Set waypoints are attributed to the SET's name in
    //         wp_<name>_bundle, so the output says where a waypoint came
    //         from without anyone having to remember.
    //  2.70 - THE MERGED FILTERS ARE NEVER CACHED. STALENESS MADE
    //         STRUCTURALLY IMPOSSIBLE.
    //         Josh, having hit 2.68's bug from the other side: "i delete
    //         all of the carried items and it still shows them in the
    //         plugin state."
    //
    //         2.68 fixed the guard by adding the missing inputs to it.
    //         That was the wrong shape of fix: it leaves a rule that has
    //         to keep being obeyed every time a field is added, and the
    //         penalty for forgetting is silent stale output rather than a
    //         failure. Two rounds were lost to it already.
    //
    //         The guard was also nearly worthless. It BUILT its comparison
    //         string by reading every config field, so the reads it was
    //         meant to avoid happened anyway; all it saved was four string
    //         splits and some assignments.
    //
    //         So the merged strings are now assigned UNCONDITIONALLY every
    //         time. The only thing still guarded is the conflict scan and
    //         its log line, which exist purely to avoid logging identical
    //         text every tick -- and if that guard is ever wrong the worst
    //         case is a stale WARNING, never stale data.
    //
    //         esSpecRaw therefore no longer gates output, and the
    //         invalidation in applyPendingConfig is no longer load-bearing.
    //  2.69 - /filter SHOWS WHAT EACH SLOT ACTUALLY HOLDS.
    //         Two rounds were spent guessing whether a filter had been typed
    //         into an entity set's field or the always-on box, because
    //         nothing exposed either. The state output reports what a filter
    //         FOUND; it never reported what the filter WAS.
    //
    //         GET /filter with no parameters now also dumps, per slot, the
    //         name, the on/off flag and all four filter strings exactly as
    //         stored, plus the four MERGED strings the scan really uses.
    //         Comparing "what I typed" with "what is merged" settles in one
    //         command what was previously inference.
    //
    //         Diagnostic only. On /filter, not in the per-tick state, so it
    //         costs nothing in the hot path.
    //
    //         Three fixes to 2.66 that its first real reading exposed:
    //
    //         (1) AN ITEM IN THE INVENTORY WITH THE TAB CLOSED READ AS
    //             not_found. It is not missing, it is not on screen, and
    //             those are different instructions: one says give up, the
    //             other says open the inventory. Now not_visible.
    //
    //         (2) id AND name WERE -1 AND THE LOWERCASED FILTER TEXT unless
    //             a widget happened to be visible, so an equipped item could
    //             not be identified at all. Both are now resolved from
    //             whichever container holds it.
    //
    //         (3) bank_qty=0 MEANT BOTH "the bank holds none" AND "the bank
    //             has never been opened this session". New ib_bank_known
    //             separates them, matching bank_available in the bank family.
    //  2.68 - EDITING A SET'S FILTER TEXT DID NOTHING UNTIL A RESTART.
    //         A bug introduced by 2.65 itself. rebuildEntitySets guards on a
    //         combined "spec" string so nothing re-parses until the config
    //         really changes -- but the spec was built from the always-on
    //         boxes plus the NAMES of the enabled sets, and never the sets'
    //         own filter text. So typing a filter into an active set changed
    //         nothing the guard could see: it returned early and the merged
    //         string kept its previous value indefinitely.
    //
    //         rebuildWaypoints has always appended "<name>=<list>", the
    //         actual content, for precisely this reason. 2.65 deviated from
    //         the model it claimed to copy and this is what that cost.
    //
    //         The spec now carries every slot's name, its on/off state and
    //         all four filter strings. Renaming a DISABLED set is included
    //         too, since that changes entity_sets_available.
    //
    //         Symptom was "carried true (0)" with a correct filter in an
    //         active set -- indistinguishable from a filter matching
    //         nothing, which is the same class of fault 2.67 addressed and
    //         the reason that diagnostic did not catch this one.
    //  2.67 - A CONFIGURED FILTER WITH ITS FAMILY SWITCHED OFF SAYS SO.
    //         Josh had a correct carried-item filter in an active entity
    //         set and got nothing, because the master "Track carried items"
    //         box was unticked. Every reading was individually honest -
    //         ib_enabled=false, ib_count=0 - and the combination still
    //         looked exactly like "the filter matches nothing", which is
    //         the failure this codebase exists to avoid.
    //
    //         New filters_configured_but_off, listing any family that has
    //         filter text but is switched off. Empty is the good case. It
    //         covers all four families, because scenery, npcs and items
    //         have had the same trap since 2.27 and nobody had been bitten
    //         by it yet only because those boxes were ticked years ago.
    //  2.66 - CARRIED ITEMS: CLICK BOXES FOR INVENTORY AND BANK ITEMS.
    //         Josh: "can we add like item ids (for example ice gloves) and it
    //         give screen coordinates for those in my inventory and in the
    //         bank. i know we can look up the inventory using http. but the
    //         bank we dont, but the plugins always manage to outline them."
    //
    //         New ib_<label>_* family, filtered exactly like the scenery and
    //         NPC families (label=, id or exact name, * to discover) and
    //         carried in entity sets alongside them.
    //
    //         PRESENCE AND POSITION ARE DELIBERATELY SEPARATE, and this is
    //         the whole design:
    //           - the COUNTS (ib_*_inv_qty, _bank_qty, _worn) come from the
    //             ItemContainer, so they are right even when the bank is
    //             scrolled elsewhere, on another tab, or shut.
    //           - the CLICK BOX comes from the widget, and is only emitted
    //             when the item is really on screen.
    //         Collapsing the two would produce the two worst readings we
    //         could ship: "you have none" when the bank simply scrolled, and
    //         a box to click when the item is not visible.
    //
    //         A SCROLLED-OUT BANK CHILD KEEPS A RECTANGLE. It is not hidden
    //         and its bounds are not empty -- they are just somewhere else,
    //         possibly over the game world. Clicking that would walk the
    //         player. So a child's bounds must INTERSECT ITS CONTAINER before
    //         the box is emitted; otherwise state is scrolled_out, meaning
    //         "it is definitely there, scroll or search for it". findItemWidget
    //         (the Blast Furnace ItemStep source) now goes through the same
    //         check and inherits the fix.
    //
    //         Bank placeholders are skipped for counting, as 2.63 established,
    //         but reported in ib_*_bank_placeholder as 2.64 established.
    //  2.65 - ENTITY SETS: THE FILTERS STOP OVERWRITING EACH OTHER.
    //         Josh: "this blast furnace scenery names etc, overwrites over
    //         scenery names ive got. for sailing, and coal rocks etc. can we
    //         have a scenery names, item names, npc names etc, global and
    //         maybe a separate tickable box for each plugin".
    //
    //         Scenery / NPC / ground item were ONE GLOBAL STRING EACH, so
    //         configuring one activity destroyed another's setup. Worse, the
    //         /filter endpoint persists to the RuneLite profile, so the loss
    //         survived a restart and looked like the plugin forgetting.
    //
    //         Ten named ENTITY SETS, deliberately on the SAME model as the
    //         waypoint bundles of 2.25 rather than a second, different idea:
    //         each slot has Enabled / Name / Scenery / NPCs / Items, and an
    //         enabled set is MERGED WITH the always-on boxes, never replaces
    //         them. So the always-on boxes keep whatever is genuinely common
    //         and each activity owns its own slot.
    //
    //         Labels are NOT prefixed with the set name, matching 2.25's
    //         reasoning: a consumer's key must not change because a set was
    //         reorganised. Duplicate labels are a real hazard here, because
    //         selectResults() skips a label it has already emitted -- the
    //         second entry is silently DROPPED, matching nothing forever
    //         while looking configured. They are now reported in
    //         entity_set_conflicts. The 24-entry cap in parseEntityFilter is
    //         reported the same way rather than quietly truncating.
    //
    //         GET /filter?entityset=<name> switches one set on and every
    //         other set off, which is what a script wants at startup. An
    //         unknown name CHANGES NOTHING and says so: turning everything
    //         off on a typo would leave the script running blind.
    //         /filter?entityset=none is the explicit way to clear.
    //
    //         New output: entity_sets_available, entity_sets_active,
    //         entity_set_conflicts.
    //  2.64 - A PLACEHOLDER IS EVIDENCE, NOT JUST NOISE.
    //         2.63 stopped counting placeholders, which made every
    //         bank_<name> honest. It also threw the placeholder away
    //         entirely, and that discarded the one thing that can tell
    //         two identical-looking readings apart.
    //
    //         bank_<name>=0 means either "the bank is empty" or "this
    //         watch entry matches nothing" - a typo like Gold_ore
    //         instead of gold ore reports 0 forever. Those are the same
    //         number, and a consumer cannot act on the first without
    //         risking the second. The Skilling Copilot's out-of-ore stop
    //         had to spend a real withdraw click to break the tie: only
    //         an empty bank can produce "count says 0" AND "the withdraw
    //         landed nothing".
    //
    //         But a placeholder CARRIES THE REAL ITEM'S NAME - that is
    //         exactly why it inflated the counts in the first place. So
    //         its presence proves the watch entry names a real item that
    //         the bank has a slot reserved for. New field per entry:
    //
    //             bank_<name>_placeholder=true|false
    //
    //         0 with placeholder=true is an EMPTY BANK, provably.
    //         0 with placeholder=false is a bank that never held it, or
    //         a mistyped entry - still ambiguous, still worth a second
    //         witness.
    //
    //         Id-based watch entries resolve to their item NAME once per
    //         entry, because a placeholder has a DIFFERENT id from the
    //         real item and could never be recognised by id.
    //
    //         Every bank_<name> consumer gains this, not just the Blast
    //         Furnace - the mining and gather bank targets read the same
    //         family of fields.
    //  2.63 - BANK PLACEHOLDERS NO LONGER COUNT AS ONE ITEM.
    //         Field report, and the experiment that settled it: 10 gold
    //         ore read 10, 5 read 5, an EMPTY slot left as a placeholder
    //         read 1, and releasing the placeholder read 0.
    //
    //         A placeholder is a distinct item id carrying the real
    //         item NAME, so the exact-name match counted it, and it
    //         contributed 1. That made "the bank is empty" and "one
    //         left" the same number, which is unusable for any consumer
    //         that wants to act on exhaustion - the Skilling Copilot
    //         out-of-ore stop had to treat 1 as 0 to work at all, and
    //         then could not be used on an item genuinely down to its
    //         last one.
    //
    //         ItemComposition.getPlaceholderTemplateId() is -1 on a real
    //         item and the template id on a placeholder. Verified
    //         present in runelite-api 1.12.35 with javap rather than
    //         taken from the wiki. Placeholders are now skipped, so an
    //         emptied slot reads 0 whether or not the placeholder was
    //         released.
    //
    //         This makes every bank_<name> count honest, not just the
    //         Blast Furnace one - the mining and gather bank targets
    //         read the same field and had the same off-by-one.
    //  2.62 — LAST-RESORT BOX FROM THE OBSTACLE'S OWN TILE.
    //         Field report: standing ONE tile from the Pollnivneach
    //         basket, the caller reported it could not find the obstacle
    //         and span the camera looking for it. Neither clickbox
    //         resolved, and V2.61 had deliberately removed every tile
    //         fallback.
    //
    //         V2.61 was right that `locations` must never produce a
    //         click box - those are the tiles the PLAYER stands on - but
    //         wrong to take this one with it. The Agility plugin entry
    //         carries the OBSTACLE's own WorldPoint, read off a real
    //         scene object. Aiming at the tile an obstacle occupies is
    //         sound; aiming at the tile you are standing on never was.
    //
    //         Box source order is now: rooftop_object, agility_plugin
    //         (clickbox), agility_tile (the object's own tile), none.
    static final String PLUGIN_OUTPUT_VERSION = "2.147";   // package-visible: the panel shows it

    // ---- THE COPILOT PREFERENCES LINK (2.92) ------------------------------
    // Every copilot_* preference had been publishing BLANK on all three VMs,
    // all day, for as long as anyone had looked. Nothing said so: the fields
    // were present and empty, which reads as "no value set" rather than "never
    // read". The suite's flip-timer guard depends on copilot_timeframe_minutes
    // and so could never check anything - it fired one "flip timer
    // unverifiable" push about ten minutes into each morning and then went
    // quiet, which is precisely what a guard looks like when it is dead.
    //
    // CAUSE: onGameTick re-ran linkToCopilot() only `if (suggestionManager ==
    // null)`, and linkToCopilot() resolves all four Copilot handles in one go.
    // Copilot has a suggestionManager from its own startUp, but its
    // preferences manager is per-account and does not exist until login. At
    // RuneLite start we therefore captured a good suggestionManager - closing
    // the gate for the rest of the session - beside a null preferences
    // manager, and never looked again.
    //
    // THIS IS THE 2.75 ROOFTOP TRAP IN A SECOND PLACE. That one was a
    // sub-object REPLACED under us; this one was a sub-object that had not
    // been BUILT yet. Both are the same rule: re-read reflected sub-objects,
    // never cache them, and never gate the re-read on a DIFFERENT handle's
    // liveness. A link check that asks about the wrong object is not a link
    // check.
    //
    // FOUR CONSEQUENCES OF A BLANK THAT NEVER SAID WHY. The null branch and
    // the exception branch of buildCopilotPreferencesState() emitted the same
    // ten empty fields and needed opposite repairs. copilot_prefs_link now
    // carries the cause into the feed - field:<name>, typescan:<name>,
    // field_null:<name>, no_field_found, no_copilot, read_error - because a
    // warning in client.log is not something an AHK script can read, and the
    // AHK script is the only thing that was ever going to notice.
    //
    // The cheap path re-reads the SAME Field every tick (one get()); the
    // name-then-type scan runs only while there is nothing, and then only
    // every ~30s. Any throw leaves the existing link untouched - a failed
    // refresh must never be worse than not refreshing.

    // ---- THE GAME CLOCK (2.85) -------------------------------------------
    // This plugin has called client.getTickCount() since 2.27, for ground-item
    // despawn timing, and has never once said the number out loud. Meanwhile
    // Emergency_Screenshot.ahk was reading game ticks off the COLOUR OF ONE
    // PIXEL, because that was the only tick it could see.
    //
    // Three facts are published, and the third is the one that matters:
    //
    //     game_tick               the counter itself
    //     game_tick_ms            wall clock when THAT tick was stamped
    //     game_tick_interval_ms   the gap from the tick before it
    //
    // game_tick_ms is what a pixel can never offer. A colour change carries no
    // timestamp, so a consumer that notices it 18ms late has no way of knowing
    // it was 18ms late. A consumer reading game_tick_ms knows exactly how long
    // ago the tick truly began, and can act at a fixed offset from the TICK
    // rather than from the moment it happened to look.
    //
    // The stamp is the FIRST statement in onGameTick, before the scene work,
    // because everything after that point is latency this plugin added.
    //
    // NO CONFIG TOGGLE, deliberately, against the master-toggle rule every
    // entity family follows. That rule exists because a filter with its family
    // switched off reads exactly like a filter matching nothing. There is no
    // filter here and nothing to gate: two field writes a tick, and no client
    // read beyond getTickCount(). A switch whose only power is to make a free
    // field absent is a way to break this silently - and with no toggle, an
    // absent game_tick has exactly one meaning: a plugin older than 2.85.
    private static final class TickStamp
    {
        final int  tick;
        final long ms;
        final long intervalMs;

        TickStamp(int tick, long ms, long intervalMs)
        {
            this.tick       = tick;
            this.ms         = ms;
            this.intervalMs = intervalMs;
        }
    }

    // ONE volatile write publishes all three together. Three separate volatile
    // fields would let a reader pick up the new timestamp beside the old tick
    // number - a wrong answer rather than a stale one, and the wrong kind of
    // wrong for a field whose whole job is saying WHEN.
    private volatile TickStamp lastTick = null;

    // The last 64 intervals. The point of keeping them is to separate the
    // jitter of the SERVER tick, which no consumer can do anything about, from
    // the jitter a consumer's own polling adds, which it can. Without the first
    // number the second cannot be judged, and the pixel-versus-plugin question
    // cannot be settled by measurement at all. Written once per tick on the
    // client thread and copied under the same lock by /tick, its only reader.
    private static final int  TICK_HIST     = 64;
    private static final long TICK_STALE_MS = 1800;   // three ticks
    private final long[] tickIntervals = new long[TICK_HIST];
    private int tickIntervalPos   = 0;
    private int tickIntervalCount = 0;
    private final Object tickLock = new Object();

    // ---- MOTHERLODE MINE (2.86) -------------------------------------------
    // Three questions the mine asks that nothing already in this plugin could
    // answer, and the honest answer to each.
    //
    // 1. HOW MUCH ROOM IS LEFT? A VARBIT. Not a timer, not an item count, not
    //    a widget read. 5558 is the sack's own contents and 5556 says whether
    //    the bigger sack has been bought; RuneLite's own Motherlode plugin
    //    reads exactly those two, so this needs no other plugin and cannot
    //    drift from what the game shows. A timer would be a guess, and a
    //    broken strut makes every such guess wrong in the one situation that
    //    matters. The pay-dirt is in no item container while it is inside the
    //    machine, so there is nothing to count. A widget would mean the sack
    //    overlay, which RuneLite draws itself, and a widget id is fragile
    //    across client versions where a varbit is not.
    //
    //    THE COUNT KEEPS RISING FOR SEVERAL TICKS AFTER A DEPOSIT, because the
    //    machine delivers over time. That lag is not noise to be smoothed
    //    away - it IS the answer to "has my deposit landed yet". So the tick
    //    and wall clock of the last CHANGE are published, and
    //    mlm_sack_still_ticks says how long it has been steady.
    //    mlm_sack_witnessed says whether this session has ever seen the number
    //    move at all, because a number nobody has observed changing is not a
    //    number to build a stop on.
    //
    // 2. IS THE MACHINE RUNNING? THE GAME SWAPS THE OBJECT, and 2.86 got the
    //    reason half wrong, so here is what Josh's live read of a broken one
    //    actually says (2026-08-28, standing at the wheel):
    //
    //        Strut          26669  no actions
    //        Broken strut   26670  Hammer
    //        Water wheel    26671  no actions
    //        Water wheel    26672  no actions
    //
    //    So a strut DOES change its name and DOES gain an action when it
    //    breaks - `#Hammer` would find one. THE WATER WHEEL DOES NOT. Both
    //    wheels are called "Water wheel", neither has a single action, and
    //    26672 is the stopped one. For the wheel, the object id is the only
    //    thing in the client that can tell running from stopped.
    //
    //    That matters because THE WHEEL IS THE THING THAT TURNS. A strut is
    //    the cause and the thing you would hammer; a stopped wheel is the
    //    effect, and the effect is what decides whether pay-dirt reaches the
    //    sack. mlm_flow_state is therefore read off the WHEELS, with the strut
    //    counts published beside it as the diagnosis.
    //
    //    2.91: A STOPPED WHEEL IS NOT A REASON TO STOP DEPOSITING. It delays
    //    the pay-dirt, it does not destroy it - the hopper holds it and the
    //    machine works through it once repaired. mlm_flow_state says why the
    //    sack is not growing; it is not permission to put things in it.
    //
    //    Ids are still used for the struts too, and counting is the reason: a
    //    `#Hammer` filter can only ever find BROKEN ones, and 0 from a filter
    //    is the ambiguous zero this suite has been bitten by repeatedly - it
    //    cannot separate "none broken" from "the filter is dead". Counting
    //    three ok beside one broken is a reading no dead filter can fake.
    //    Every id is a SYMBOL from ObjectID rather than a typed number, so a
    //    rename in a future runelite-api fails the build instead of matching
    //    nothing for ever.
    //
    //    mlm_flow_state has FOUR values, because a wheel nobody can see is not
    //    a turning wheel. `unknown` - none tracked, so not in the mine, or the
    //    scene has not been walked yet - is a different repair from `flowing`,
    //    and reading it as "fine" is how a module deposits into a machine that
    //    is not running.
    //
    // 3. WHEN WILL THE VEIN I AM MINING RUN OUT? IT CANNOT BE KNOWN, and
    //    saying so plainly is the useful part. How much pay-dirt a vein has
    //    left is server-side: no varbit, no widget, no countdown. RuneLite's
    //    own Motherlode plugin publishes none either - it only highlights the
    //    veins that are active right now. Anything printed here as a vein
    //    countdown would be invented, and an invented number mislabels rather
    //    than failing loudly. mlm_vein_life_source=none says it in the feed so
    //    a consumer never has to infer it from silence.
    //
    //    What IS knowable is measured instead. A vein that depletes is
    //    replaced by a depleted one (26665-26668) on the same tile, and
    //    replaced back when it respawns; both swaps arrive as spawn events.
    //    The OBSERVED gap between them gives a real countdown for every
    //    depleted vein in view. mlm_eta_source says whether enough of the mine
    //    has been watched for that number to mean anything; until it has, the
    //    eta is -1 rather than a plausible-looking guess.
    //
    // The tracking is EVENT DRIVEN, not a per-tick tile walk: the struts sit
    // about twenty-five tiles from the ore faces, so a radius that saw them
    // from the veins would cost a scan of most of the scene every tick. Spawn
    // events cost nothing when nothing changes. The price is that a scene
    // already loaded when the toggle went on has never fired an event, so one
    // full-scene walk seeds the maps on enable, and on any change of the map
    // regions - which covers login, hop and teleport without a region table.
    //
    // mlm_strut_N and mlm_dep_N are DISTANCE RANKS re-dealt every tick, like
    // every other indexed family here. The world coordinates are the identity;
    // never store the index.

    // RuneLite's own MotherlodePlugin.SACK_SIZE / SACK_LARGE_SIZE, read out of
    // the resolved client jar with javap rather than off the wiki. They are
    // the only two numbers here that are not measured, so mlm_sack_max_seen
    // publishes the largest count actually observed - if the game ever changes
    // them, the disagreement is visible instead of silent.
    private static final int MLM_SACK_SIZE       = 108;
    private static final int MLM_SACK_LARGE_SIZE = 189;

    // "The number stopped moving" is a convenience threshold over
    // mlm_sack_still_ticks, which is the fact. It is NOT how a deposit is
    // detected - see MLM_FLIGHT below for why it cannot be.
    private static final int MLM_SETTLE_TICKS = 4;

    // 2.90, MEASURED. Josh deposited a full inventory twice on 2026-08-28:
    //     t=386 Pay-dirt 27 -> 0      t=665 Pay-dirt 27 -> 0
    //     t=398 SACK count=35 +27     t=677 SACK count=62 +27
    // TWELVE TICKS both times, arriving as ONE change, no trickle. Which
    // means 2.89's mlm_sack_state was wrong in the dangerous direction: for
    // those twelve ticks the sack count had not moved for ages, so it read
    // "settled" while 27 pay-dirt was in the air. A consumer checking "is
    // there room for another load" in that window is told there are 27 more
    // spaces than there really are, and overflows.
    //
    // A steadiness threshold cannot fix that, however it is tuned: the gap
    // being measured starts BEFORE the deposit, not after it. The deposit
    // itself has to be the trigger, and the inventory is where it is visible.
    // 30 ticks is the outstanding-delivery timeout: comfortably past the
    // measured 12, and mlm_flight_last_ticks republishes the real figure
    // every trip so this constant is checkable against reality.
    private static final int MLM_FLIGHT_MAX_TICKS = 30;

    // The item the hopper takes, confirmed from Josh's own run log rather
    // than from a wiki: "INV Pay-dirt 27 -> 0 (-27)" at the hopper. ONE name,
    // not a table, and it is checked against reality every tick -
    // mlm_paydirt_name says what is being watched and mlm_paydirt_seen says
    // whether it has ever matched anything. A wrong name reads as
    // seen=false for ever, which is loud, rather than as an empty inventory,
    // which is silent.
    private static final String MLM_PAYDIRT = "Pay-dirt";

    // 2.90. A scene rebuild fires spawn events for the WHOLE mine at once:
    // Josh's log has ~190 vein transitions in tick 402, against one or two a
    // tick while actually mining. Reported individually they buried the run
    // in 380 lines, and any non-zero gap among them would have gone straight
    // into the respawn statistics as a real observation. Over this many in
    // one tick is a resync, not the mine changing.
    private static final int MLM_RESYNC_TRANSITIONS = 12;

    // Raised from 3 by the same log. The three genuine samples were 34t,
    // 102t and 175t - a mean over that spread is a number nobody should plan
    // a click on, so the raw list and the spread are published beside it and
    // the eta stays -1 for longer.
    private static final int MLM_ETA_MIN_SAMPLES = 8;
    // A gap longer than this is not a respawn - it is a tile that left the
    // scene and came back, or a session boundary. Same reasoning as the game
    // clock's 60s interval reject in stampGameTick().
    private static final int MLM_RESPAWN_MAX_TICKS = 600;
    private static final int MLM_RESPAWN_HIST      = 32;
    private static final int MLM_LIST_CAP          = 10;
    private static final int MLM_TICK_MS           = 600;   // nominal - the real one is game_tick_interval_ms

    // tile -> {state, sinceTick, eventTick, seeded}. state 1 = active vein,
    // 2 = depleted, and NEGATIVE means that state with the object currently
    // absent. A morph despawns before it spawns, so dropping the entry on the
    // despawn would throw away the depletion time the whole respawn
    // measurement is built on. seeded=1 marks an entry created by the scene
    // walk rather than witnessed depleting, and its first respawn is not
    // sampled - that gap would be measured from the walk, not the depletion.
    private final Map<Long, int[]>   mlmVeins  = new HashMap<>();
    private final Map<Long, Integer> mlmStruts = new HashMap<>();
    private final Map<Long, Integer> mlmWheels = new HashMap<>();

    private int[]   mlmRegions     = null;
    private boolean mlmSeedPending = true;
    private int     mlmSeededTick  = -1;
    // Read by the four scene subscribers, which fire tens of thousands of
    // times on a scene load. Refreshed once a tick so they cost an int test
    // rather than a config proxy call each.
    private volatile boolean mlmWasEnabled = false;

    private int     mlmSackLast        = -1;
    private int     mlmSackMaxSeen     = -1;
    private int     mlmSackDelta       = 0;
    private int     mlmSackChangedTick = -1;
    private long    mlmSackChangedMs   = -1;
    private boolean mlmSackWitnessed   = false;

    // 2.88 - the last 16 CHANGES to the sack count, as {tick, delta}. Josh
    // deposited twice and got +3 then +5, which is the whole reason this
    // exists: mlm_sack_delta is the last change alone, and from one number
    // there is no telling a deposit that arrived in one lump from a delivery
    // still in progress. MLM_SETTLE_TICKS is a GUESS until this list has
    // watched a full inventory go in, and a settle that fires between two
    // arrivals is the failure mode - it would report room that is about to
    // be taken.
    private static final int MLM_SACK_HIST = 16;
    private final int[] mlmSackHistTick  = new int[MLM_SACK_HIST];
    private final int[] mlmSackHistDelta = new int[MLM_SACK_HIST];
    private int mlmSackHistPos = 0, mlmSackHistCount = 0;

    // 2.90 - pay-dirt in the air. A deposit leaves the inventory instantly
    // and reaches the sack twelve ticks later, and NOTHING in the sack
    // reading marks the difference between "not arrived yet" and "settled".
    private int     mlmPaydirtId     = -1;
    private int     mlmPaydirtLast   = -1;
    private boolean mlmPaydirtSeen   = false;
    private int     mlmFlight        = 0;
    private int     mlmFlightSince   = -1;
    private int     mlmFlightLast    = -1;   // measured delay of the last completed delivery

    // Vein transitions seen this tick, reported at the tick boundary so a
    // whole-scene resync can be recognised as one event rather than as two
    // hundred separate observations. {key, prev, st, gap}.
    private final List<long[]> mlmVeinPending = new ArrayList<>();

    private final int[] mlmRespawn = new int[MLM_RESPAWN_HIST];
    private int mlmRespawnPos = 0, mlmRespawnCount = 0, mlmRespawnLast = -1;

    // ---- 2.89, THE RUN LOGGER --------------------------------------------
    // Changes only, never state. A tick-by-tick dump of the same numbers
    // buries the handful of transitions that answer anything, and this file
    // has to stay readable by a person as well as parseable by a machine.
    //
    // The INVENTORY half is why it exists. Two sack readings cannot separate
    // "5 were deposited and landed at once" from "27 were deposited and 5
    // have arrived so far", and MLM_SETTLE_TICKS rests on that difference. A
    // line reading "Pay-dirt 27 -> 0" immediately before the SACK lines
    // settles it with nothing counted by hand. Names come from
    // ItemComposition, so there is no item table to rot - whatever is in the
    // inventory names itself.
    //
    // The cap is a RUNAWAY STOP, not a budget, and it says so in the file
    // when it bites. A log that silently stopped hours ago is worse than no
    // log, because it reads as "nothing happened".
    private static final long MLM_LOG_MAX_BYTES = 4_000_000L;
    private static final int  MLM_LOG_TAIL_LINES = 4000;
    private static final java.time.format.DateTimeFormatter MLM_LOG_TS =
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private final StringBuilder mlmLogPending = new StringBuilder();
    private boolean mlmLogOn      = false;
    private boolean mlmLogCapHit  = false;
    private boolean mlmLogWarned  = false;
    private String  mlmLogPath    = "";
    private long    mlmLogBytes   = -1;
    private boolean mlmInvSeeded  = false;
    private final Map<Integer, Integer> mlmInvPrev   = new HashMap<>();
    private final Map<Long, Integer>    mlmStrutPrev = new HashMap<>();
    private final Map<Long, Integer>    mlmWheelPrev = new HashMap<>();

    // 2.87: the human page behind /motherlode, built on the CLIENT THREAD in
    // appendMotherlode and only read by the HTTP thread - same rule as
    // wgReportBlock. /state carries the same numbers as sixty-odd separate
    // lines, which is not a thing anyone can watch a sack fill in.
    private volatile String mlmReportBlock = "";

    // Refreshed by every GameStateChanged event — lets the .txt report the
    // precise client state (LOGIN_SCREEN, LOGGING_IN, LOADING, LOGGED_IN,
    // CONNECTION_LOST, HOPPING, LOGIN_SCREEN_AUTHENTICATOR, STARTING, UNKNOWN)
    // even when GameTick isn't firing (connection dropped, game world unloaded).
    private volatile GameState lastGameState = GameState.UNKNOWN;

    // Last system / engine / welcome / broadcast chat message, captured by
    // onChatMessage. Useful for the AHK side to detect update countdowns,
    // disconnect notices, welcome banners, etc. without its own scanning.
    private String lastSystemMessage   = "";
    private long   lastSystemMessageMs = 0;

    // Plugin v2.2 — Tracks the most recent in-game player name. After
    // logout, client.getLocalPlayer() returns null and the generic
    // ge_visual_aid.txt would normally be the only file written. We
    // keep this so writeRaw can ALSO write to the player-named file
    // (e.g. Gump12_ge_visual_aid.txt) after logout, preventing the
    // stale-file scenario where consumers monitoring the named file
    // see logged_in=true indefinitely after the player has logged out.
    // v2.15 — No longer used: output collapsed to a single generic file.

    // Plugin v2.4 — ScheduledExecutorService for 1Hz idle writes when not
    // LOGGED_IN. Replaces the v2.3 ClientTick approach which empirically
    // didn't fire while logged out in this RuneLite version. The scheduler
    // is created in startUp() and cancelled cleanly in shutDown() so the
    // plugin doesn't leak threads when disabled.
    private ScheduledExecutorService idleWriteScheduler = null;
    private ScheduledFuture<?>       idleWriteTask      = null;

    // Plugin v2.13 — Local HTTP server serving the latest state string at
    // http://127.0.0.1:<port>/state. latestState is written by writeRaw on
    // the game/scheduler thread and read by the HTTP thread; volatile gives
    // safe publication so the endpoint never serves a half-written buffer.
    private HttpServer      httpServer  = null;
    // 2.110: THE VERSION IS ON /state FROM THE FIRST MILLISECOND. This was
    // "status=starting\n" and nothing else, so for the second or so between
    // the HTTP server binding and the first write, /state answered 200 with
    // no plugin_output_version in it - and 2.99 made that the field machines
    // compare between builds. A reader could not tell "just started" from
    // "a plugin so old it has no version field". Observed by the dev
    // launcher, which reported "UP - plugin , , RuneLite" and meant it.
    private volatile String latestState =
            "plugin_output_version=" + PLUGIN_OUTPUT_VERSION + "\n"
            + "game_state=STARTING\n"
            + "status=starting\n";

    // Plugin v2.21 — Scene/tile/camera block. Computed on the client thread
    // in onGameTick and published here; buildUiState() and baseIdleHeader()
    // only read the cached string, so the 1Hz idle writer thread (and the
    // HTTP handler behind it) never touch Perspective or the scene, neither
    // of which is safe off the client thread.
    private volatile String sceneStateBlock = "";
    // 2.139: published separately from the scene block, so the scene gate
    // cannot take the widget geometry down with it. See updateWidgetState.
    private volatile String widgetStateBlock = "";
    private volatile long   sceneStateMs    = 0;

    // Parsed form of config.waypointList(), rebuilt only when the raw config
    // string changes so we are not re-parsing text every tick.
    private String             waypointSpecRaw = null;
    private final List<String> wpNames  = new ArrayList<>();
    // {x1, y1, x2, y2, plane, isCluster}. A single tile has x2==x1, y2==y1.
    private final List<int[]>  wpCoords = new ArrayList<>();
    private final List<String> wpBundle = new ArrayList<>();   // owning bundle, "" = always-on list
    private final List<String> wpConflicts = new ArrayList<>();
    private String             wpActiveBundles = "";
    private static final int   WP_BUNDLE_SLOTS = 10;

    // Plugin v2.65 — Entity sets. The always-on filter box for each family
    // merged with every ENABLED set, rebuilt only when the configuration
    // actually changes rather than on every tick.
    private static final int   ES_SLOTS      = 10;
    private static final int   ES_FILTER_CAP = 24;   // parseEntityFilter's own limit
    private String             esSpecRaw     = null;
    // 2.83: the always-on Widgets box plus every enabled set's widgets.
    private volatile String    esWidgets     = "";
    private String             esScenery     = "";
    private String             esNpcs        = "";
    private String             esItems       = "";
    private String             esActive      = "";
    private String             esAvailable   = "";
    private String             esConflicts   = "";
    private String             esBoxes       = "";   // v2.66 carried items
    // V2.28: id -> scenery name. Only non-morphing objects are cached; an
    // impostor's name depends on game state and must be resolved each time.
    private final Map<Integer, String> objNameCache = new HashMap<>();

    // V2.33 — Shortest Path bridge. pendingPath is written by the HTTP
    // handler thread and consumed on the client thread in onGameTick.
    private volatile int[]  pendingPath   = null;   // {x, y, plane} or {} to clear
    private int[]           pathTarget    = null;   // last target actually applied
    private Object          spPlugin      = null;   // cached ShortestPathPlugin instance
    private java.lang.reflect.Method spRestart   = null;
    private java.lang.reflect.Method spTargetsAt = null;   // 2.117, new API only
    private volatile String          spApi       = "none"; // int_set | string_int_targets
    private java.lang.reflect.Field  spPathfield = null;
    private java.lang.reflect.Method spGetPath   = null;
    private java.lang.reflect.Method spPacked    = null;
    private java.lang.reflect.Method wpuPack     = null;
    private java.lang.reflect.Method wpuX        = null;
    private java.lang.reflect.Method wpuY        = null;
    private java.lang.reflect.Method wpuPlane    = null;
    private java.lang.reflect.Method spTransports = null;
    private java.lang.reflect.Method spTrInfo     = null;
    private java.lang.reflect.Method spTrType     = null;
    private boolean         spLinkTried   = false;

    // V2.36 — Remote config writes, queued by the HTTP thread and applied on
    // the client thread. Short name -> {configKey, type} where type is
    // s(tring), i(nt) or b(oolean).
    private final List<String[]> pendingConfig = new ArrayList<>();

    // V2.37 — world hop request, queued by the HTTP thread.
    // V2.38 — player activity tracking, updated on the client thread.
    private int  actAnimation      = -1;
    private long actAnimChangedMs  = 0;
    private int  actLastAnimation  = -1;
    private long actLastNonIdleMs  = 0;
    private WorldPoint actLastLoc  = null;
    private boolean    actMoved    = false;

    private volatile int    pendingHopWorld = -1;

    // 2.72: remote plugin control. Josh: "'rooftop agility improved' never
    // seems to load, i have to turn it off then on. Then it works."
    //
    // A RESTART IS TWO PHASES ON PURPOSE - stopped now, started a few ticks
    // later - because that is what fixes it by hand. A same-tick stop and
    // start gives the plugin no chance to notice the region again, which is
    // the whole reason for doing it.
    //
    // The listing is rebuilt on the CLIENT THREAD each tick and read from
    // the volatile snapshot by the HTTP thread, the same discipline the
    // scene block uses. Plugin metadata is not scene data, but there is no
    // reason to have two rules.
    // 2.73: NOT on the client thread, and not on the HTTP thread either.
    // Starting or stopping a plugin registers and unregisters EventBus
    // subscribers. Doing that from inside onGameTick means mutating the
    // subscriber list while the bus is still dispatching that very tick,
    // which throws - caught, logged, and the plugin never actually
    // cycled. That is why 2.72 queued the restart, said "queued", and
    // nothing happened. RuneLite's own plugin panel uses a separate
    // executor for exactly this reason, so this does too.
    private volatile String pluginActionStatus  = "idle";
    private volatile String pluginListSnapshot  = "";
    private ExecutorService pluginExec = null;
    private Object          hopTarget       = null;   // net.runelite.api.World
    private int             hopTicksLeft    = 0;
    private int             hopLastRequested = -1;
    private String          hopStatus       = "idle";

    // V2.40 — Agility plugin reflection handles.
    private Object  agPlugin        = null;
    private boolean agLinkTried     = false;
    private java.lang.reflect.Method agObstacles = null;
    private java.lang.reflect.Method agMarks     = null;
    private java.lang.reflect.Method agLevel     = null;
    private java.lang.reflect.Method agSession   = null;
    private java.lang.reflect.Method agStick     = null;
    private java.lang.reflect.Method agShortcut  = null;
    private java.util.Set<?>         agTrapIds   = null;

    // V2.43 — Rooftop Agility Improved reflection handles.
    private Object  rtPlugin      = null;
    private Object  rtManager     = null;
    private boolean rtLinkTried   = false;
    private java.lang.reflect.Method rtGetCourse   = null;
    private java.lang.reflect.Method rtGetMarks    = null;
    private java.lang.reflect.Method rtIsStopping  = null;
    private java.lang.reflect.Method rtNextObs     = null;
    private java.lang.reflect.Method rtCurObs      = null;
    private java.lang.reflect.Method rtDoing       = null;
    private java.lang.reflect.Field  rtCourseId    = null;
    private java.lang.reflect.Field  rtCourseObs   = null;
    private java.lang.reflect.Field  rtObsId       = null;
    private java.lang.reflect.Field  rtObsLocs     = null;
    private java.lang.reflect.Field  rtObsMin      = null;
    private java.lang.reflect.Field  rtObsMax      = null;
    private java.lang.reflect.Method rtObsTile     = null;

    // V2.49 — Sailing plugin reflection handles.
    private Object  slTracker     = null;
    private boolean slLinkTried   = false;
    // V2.51 — WHY the link failed. sail_plugin_found=false on its own is a
    // dead end: the reason existed only in the client log, so diagnosing it
    // meant going and finding that log. Reported in the state instead.
    private String  slLinkError   = "";
    private java.lang.reflect.Method slGetBoat  = null;
    private java.lang.reflect.Method slHull     = null;
    private java.lang.reflect.Method slHelm     = null;
    private java.lang.reflect.Method slMast     = null;
    private java.lang.reflect.Method slCargo    = null;
    private java.lang.reflect.Method slHooks    = null;
    private java.lang.reflect.Method slCapacity = null;
    private java.lang.reflect.Method slHullTier = null;
    private java.lang.reflect.Method slSizeCls  = null;
    private java.lang.reflect.Method slHookTier = null;
    // V2.50 — CargoHoldTracker's own private capacity calculations.
    private Object slCargoTracker = null;
    private java.lang.reflect.Method slUsedCap = null;
    private java.lang.reflect.Method slMaxCap  = null;

    // V2.48 — Incoming projectile tracking. Written from the event thread,
    // read on the client thread, so kept volatile and primitive.
    private volatile int  attLastProjectile = -1;
    private volatile long attLastProjectileMs = 0;
    private volatile int  attProjectileCount  = 0;
    // 2.128 — ticks of flight left when last seen. Same thread rules.
    private volatile int  attLastProjectileCycles = -1;

    // 2.129 — the NPCs around the player and what each one OFFERS, built on
    // the client thread in appendAttackStyle and served by /attack. Josh:
    // "cant it show the npcs near me and what their actions are? we can see
    // when im in combat, cant we see what im in combat with and what they are
    // attacking me with". It is a cached string for the same reason every
    // other scene reading here is one: wv.npcs() must not be touched from the
    // HTTP thread.
    // 2.130 — HOW LONG A SEEN PROJECTILE STYLE OUTRANKS ADJACENCY.
    //
    // Josh, on tormented gorillas: "it did pray correctly however kept
    // resetting back to melee when i was next to them, even though they were
    // attacking me with range or mage. so they would attack with mage, id
    // pray mage, then back to melee, then mage etc... it never did a melee
    // attack whilst it was maging or ranging me."
    //
    // MEASURED ARITHMETIC, not a theory: ATT_PROJ_MS was 1500ms and a gorilla
    // attacks every 4 game ticks = 2400ms. So for ~900ms of every cycle the
    // projectile reading had lapsed, adjacency was the only evidence left,
    // and adjacency can only ever say MELEE. The flap was once per attack,
    // exactly as he describes it.
    //
    // 4000ms covers one 2400ms cycle with margin. A monster that genuinely
    // switches TO melee therefore keeps the old overhead for at most about
    // one and a half attacks, which is the price of not flapping every cycle.
    // Published as att_projectile_hold_ms so the number stays checkable
    // against a real attack interval - same discipline as
    // mlm_sack_settle_ticks.
    private static final long ATT_PROJ_MS      = 1500;   // "in flight now"
    private static final long ATT_PROJ_HOLD_MS = 4000;   // "still using that style"

    private volatile long   attProjHoldMs    = 0;
    private volatile int    attProjHoldId    = -1;       // which attacker it was
    private volatile String attProjHoldStyle = "";

    // 2.131 — WHAT THE NPC ACTUALLY DID, ONE LINE PER ATTACK.
    //
    // Josh: "is there anyway of just identifying the NPC and seeing what
    // attack style he is using on the plugin. Because some rarely bosses have
    // a ranged melee attack. Is there anyway to show what attack style that
    // NPC is using at the time".
    //
    // THE ANSWER IS NO, AND IT IS NOT A LIMITATION OF THIS PLUGIN. Checked
    // with javap against runelite-api 1.13.4: Actor has getAnimation,
    // getPoseAnimation, getGraphic, getCombatLevel, getInteracting - and
    // NOTHING about attack style. The game never labels an attack, so every
    // style reading anywhere in this suite is an inference. His "ranged melee
    // attack" is precisely the case inference gets wrong: an attack with no
    // projectile, which adjacency can only call MELEE.
    //
    // WHAT IS OBSERVABLE IS THE ATTACK ITSELF. Each distinct attack of an NPC
    // plays a distinct ANIMATION id, and a ranged-styled attack with no
    // projectile still has its own animation, different from that NPC's real
    // melee animation. So the raw observations are logged and NOTHING is
    // inferred from them: name, id, animation, the projectile that followed,
    // the graphic, the distance. Once an animation has been SEEN to go with a
    // style, that pairing is a measurement rather than a guess - which is the
    // only way anything here is allowed to learn an id.
    private static final int ATT_SEEN_MAX = 24;
    private final String[] attSeen      = new String[ATT_SEEN_MAX];
    private final int[]    attSeenAnim  = new int[ATT_SEEN_MAX];
    private final int[]    attSeenNpcId = new int[ATT_SEEN_MAX];
    private final int[]    attSeenTick  = new int[ATT_SEEN_MAX];
    private final int[]    attSeenProj  = new int[ATT_SEEN_MAX];
    private volatile int   attSeenPos   = 0;     // next slot to write
    private volatile int   attSeenCount = 0;
    private volatile String attSeenBlock = "att_seen_state=no_reading_yet\n";
    // 2.132 - the cumulative catalogue's flush cadence. 30s, because the file
    // is only valuable as an accumulation and losing the last half minute of a
    // session matters far less than writing on every swing.
    private static final long ATT_LOG_FLUSH_MS = 30_000;
    private static final int  ATT_LOG_SHOW     = 40;   // runaway stop, not a budget
    private volatile long attLogFlushedMs = 0;
    // 2.133 — THE GAP BETWEEN ONE NPC'S ANIMATIONS, WHICH IS HOW AN ATTACK IS
    // TOLD FROM A BLOCK. An NPC plays a defend animation when WE hit it, and
    // that animation passes every gate the attack log has: it is an NPC, it is
    // interacting with us, and its animation is not -1. So a block lands in
    // the catalogue looking exactly like a mystery attack with no projectile -
    // which is the one verdict Josh is hunting, so polluting it matters.
    //
    // An attack fires on the monster's own cadence (4-5 ticks, in an attack
    // slot). A block fires when our weapon lands, so its gaps are ragged and
    // can be shorter than any attack speed. The gap is published RAW and
    // nothing concludes from it, because "which cadence is an attack" is per
    // monster and per weapon and nobody here has measured one.
    // 2.134 - PER NPC, NOT ONE SLOT. 2.133 kept a single last-NPC/last-tick
    // pair, which works with one attacker and is useless in a crowd: at Zulrah
    // consecutive animations come from different NPCs, so the gap was -1 on
    // every single row Josh collected. A one-slot cache for a per-entity fact
    // is the same mistake as the one-slot projectile pairing above, found in
    // the same output.
    private final java.util.Map<Integer, Integer> attLastAnimTickByNpc =
            new java.util.HashMap<>();
    private volatile int attProjUnsourced = 0;
    private volatile int attProjAmbiguous = 0;
    private volatile int attProjPaired    = 0;
    private volatile int attProjBossMismatch = 0;
    private volatile String attLogBlock = "att_log_state=no_reading_yet\n";

    private volatile String attSummaryBlock = "att_summary_state=no_reading_yet\n";
    private volatile String attNearbyBlock = "att_nearby_state=no_reading_yet\n";
    private volatile int    attNearbyTick  = -1;
    private static final int ATT_NEAR_TILES = 10;   // a runaway stop, not a budget
    private static final int ATT_NEAR_MAX   = 16;

    // V2.48 — parsed bank watch list.
    private String             bankSpecRaw = null;
    private final List<String> bankNames   = new ArrayList<>();
    private final List<String> bankMatch   = new ArrayList<>();   // lowercase name, or "" if id
    private final List<Integer> bankIds    = new ArrayList<>();   // -1 if name

    // V2.47 — Rune item ids (from ItemID). Elemental and combination runes
    // first, then the rest. Combination runes list the two elements they
    // satisfy so they can be credited to both.
    private static final String[][] RUNE_TYPES = {
            { "air",     "556"   }, { "water",  "555"   },
            { "earth",   "557"   }, { "fire",   "554"   },
            { "mind",    "558"   }, { "body",   "559"   },
            { "cosmic",  "564"   }, { "chaos",  "562"   },
            { "nature",  "561"   }, { "law",    "563"   },
            { "death",   "560"   }, { "astral", "9075"  },
            { "blood",   "565"   }, { "soul",   "566"   },
            { "wrath",   "21880" }, { "sunfire","28929" }
    };
    // { itemId, elementA, elementB }
    private static final String[][] RUNE_COMBOS = {
            { "4695", "mist",  "air",   "water" },
            { "4696", "dust",  "air",   "earth" },
            { "4698", "mud",   "water", "earth" },
            { "4697", "smoke", "air",   "fire"  },
            { "4694", "steam", "water", "fire"  },
            { "4699", "lava",  "earth", "fire"  }
    };
    private static final int RP_TYPE_1 = 29,   RP_TYPE_2 = 1622, RP_TYPE_3 = 1623;
    private static final int RP_QTY_1  = 1624, RP_QTY_2  = 1625, RP_QTY_3  = 1626;

    // V2.46 — Blast Furnace varbits (from VarbitID). {name, varbit} pairs,
    // ores first then bars, matching the order the game lists them.
    private static final String[][] BF_CONTENTS = {
            { "copper_ore",      "959"   }, { "tin_ore",         "950"   },
            { "iron_ore",        "951"   }, { "coal",            "949"   },
            { "mithril_ore",     "952"   }, { "adamantite_ore",  "953"   },
            { "runite_ore",      "954"   }, { "silver_ore",      "956"   },
            { "gold_ore",        "955"   }, { "lead_ore",        "18167" },
            { "nickel_ore",      "18168" },
            { "bronze_bar",      "941"   }, { "iron_bar",        "942"   },
            { "steel_bar",       "943"   }, { "mithril_bar",     "944"   },
            { "adamantite_bar",  "945"   }, { "runite_bar",      "946"   },
            { "silver_bar",      "948"   }, { "gold_bar",        "947"   },
            { "lead_bar",        "18169" }, { "cupronickel_bar", "18170" }
    };
    private static final int BF_VB_COFFER      = 5357;
    private static final int BF_VB_BARS_HOT    = 936;
    private static final int BF_VB_COAL_NEEDED = 940;
    private static final int BF_VB_TEMPERATURE = 937;
    private static final int BF_VB_BROKEN_PIPE = 938;
    private static final int BF_VB_FUEL_LOW    = 939;
    // RuneLite's coffer overlay uses this rate, so our countdown matches it.
    private static final float BF_COST_PER_HOUR = 72000.0f;

    // V2.45 — Easy Blast Furnace reflection handles.
    private Object  bfPlugin      = null;
    private Object  bfHandler     = null;
    private Object  bfObjects     = null;
    private boolean bfLinkTried   = false;
    private java.lang.reflect.Method bfGetSteps   = null;
    private java.lang.reflect.Method bfGetMethod  = null;
    private java.lang.reflect.Method bfTooltip    = null;
    private java.lang.reflect.Method bfObjGet     = null;
    private java.lang.reflect.Method bfEnabled    = null;
    private java.lang.reflect.Method bfItemIds    = null;
    private java.lang.reflect.Method bfObjectId   = null;
    private java.lang.reflect.Method bfWidgetId   = null;
    private java.lang.reflect.Method bfWorldPoint = null;

    // V2.43 — parsed widget list.
    private String            wgSpecRaw = null;
    private final List<String> wgNames  = new ArrayList<>();
    // 2.82: one label, several ids, first that resolves wins.
    //
    // The same thing lives in a DIFFERENT WIDGET depending on what is open.
    // Inventory slot 1 is 149.0.0 normally, 15.3.0 with the bank open and
    // 467.0.0 at the Grand Exchange - and the normal and GE ones only have a
    // rectangle when the slot is occupied, while the bank one has one either
    // way. No single id answers "where is slot 1"; the answer is whichever
    // of them is live, which is a thing only the client can say.
    //
    // Deliberately GENERAL rather than an inventory special case, and
    // deliberately NOT a hardcoded table of group numbers: the ids stay
    // data in the coordinates INI, and a chain that resolves nothing says
    // not_found rather than quietly pointing at the wrong interface.
    private final List<WidgetSpec> wgSpecs = new ArrayList<>();

    /** One labelled widget: a click inset and the ids to try, in order. */
    private static final class WidgetSpec
    {
        int inset = 100;
        final List<int[]> chain = new ArrayList<>();   // each {group, child, index}

        String describe()
        {
            StringBuilder b = new StringBuilder();
            for (int[] c : chain)
            {
                if (b.length() > 0) b.append("|");
                b.append(c[0]).append(".").append(c[1]);
                if (c[2] >= 0) b.append(".").append(c[2]);
            }
            if (inset != 100) b.append("@").append(inset);
            return b.toString();
        }
    }
    // 2.81: /widgets renders this. Built on the CLIENT THREAD in
    // appendWidgets like everything else that touches widget geometry, and
    // read by the HTTP thread - so it is a volatile snapshot, never a live
    // client read from the handler.
    private volatile String wgReportBlock = "";

    // V2.41 — ordered course and where we have got to.
    private String            agCourseRaw   = null;
    private final List<int[]> agCourse      = new ArrayList<>();   // {x, y, plane}
    private int               agProgress    = 0;
    private volatile int      pendingAgStep = Integer.MIN_VALUE;

    // V2.37 — Runite Rocks reflection handles.
    private Object spRunite        = null;
    private boolean runiteLinkTried = false;
    private java.lang.reflect.Method rrWorldMap   = null;
    private java.lang.reflect.Method rrTrkWorld   = null;
    private java.lang.reflect.Method rrTrkRocks   = null;
    private java.lang.reflect.Method rrRockAvail  = null;
    private java.lang.reflect.Method rrRockRespawn= null;
    private java.lang.reflect.Method rrRockSeen   = null;
    private java.lang.reflect.Method rrRockAcc    = null;
    private java.lang.reflect.Method rrRockRock   = null;
    private java.lang.reflect.Method rrRockName   = null;
    private java.lang.reflect.Method rrRockLoc    = null;
    private java.lang.reflect.Method rrRockPoint  = null;
    private static final String[][] REMOTE_KEYS = {
            { "items",       "groundItemFilter",       "s" },
            { "npcs",        "npcFilter",              "s" },
            { "scenery",     "gameObjectFilter",       "s" },
            { "waypoints",   "waypointList",           "s" },
            { "radius",      "objectSearchRadius",     "i" },
            { "max",         "objectMaxResults",       "i" },
            { "tolerance",   "objectAnchorTolerance",  "i" },
            { "itemson",     "groundItemsEnabled",     "b" },
            { "npcson",      "npcTrackingEnabled",     "b" },
            { "sceneryon",   "gameObjectsEnabled",     "b" },
            { "carried",     "itemBoxFilter",          "s" },   // v2.66
            { "carriedon",   "itemBoxesEnabled",       "b" },
            { "waypointson", "waypointsEnabled",       "b" },
            // 2.83: the always-on WIDGET box and its master toggle, so the
            // family is reachable through /filter like every other one. It
            // was only ever writable through /config, which meant the
            // tracker's filter tab could edit each set's widgets but not
            // the general list they all merge with.
            { "widgets",     "widgetList",             "s" },
            { "widgetson",   "widgetsEnabled",         "b" },
            { "hoveron",     "hoverTileEnabled",       "b" },
            { "cameraon",    "cameraStateEnabled",     "b" },
            { "canvason",    "canvasGeometryEnabled",  "b" },
            { "loadon",      "loadingLinesEnabled",    "b" },
            { "moveon",      "movementFlagsEnabled",   "b" },
            { "pathon",      "pathTrackingEnabled",    "b" },
            { "aggroon",     "aggroTimerEnabled",      "b" },
            { "sceneon",     "sceneTrackingEnabled",   "b" }
    };
    // 2.78 — the ten entity-set slots, writable over /filter.
    // set<N><field>, e.g. set3scenery=Bank booth  or  set3on=1.
    // The right-hand side is the CONFIG KEY SUFFIX, so this is a spelling
    // map for the query parameter and not a second list of what exists —
    // the slots themselves are still whatever GEVisualAidConfig declares.
    private static final java.util.regex.Pattern ES_KEY =
            java.util.regex.Pattern.compile("^set(\\d{1,2})(scenery|npcs|items|carried|waypoints|widgets|name|on)$");
    private static final java.util.Map<String, String> ES_FIELDS = new java.util.HashMap<>();
    static
    {
        ES_FIELDS.put("scenery",   "Scenery");
        ES_FIELDS.put("npcs",      "Npcs");
        ES_FIELDS.put("items",     "Items");
        ES_FIELDS.put("carried",   "Boxes");     // the config key is Boxes
        ES_FIELDS.put("waypoints", "Waypoints");
        ES_FIELDS.put("widgets",   "Widgets");    // 2.83
        ES_FIELDS.put("name",      "Name");
        ES_FIELDS.put("on",        "Enabled");
    }

    private static final int   WP_MAX_CLUSTER_TILES = 400;

    // Plugin v2.21 — NPC aggression tracking. anchorA is the older of the two
    // tiles the server remembers, anchorB the newer. aggroKnown stays false
    // until we have seen a movement large enough to guarantee both anchors
    // were re-seated under the player (teleport / dungeon / loading zone),
    // because before that the real anchors are unknowable client-side.
    private static final int  AGGRO_SAFE_RADIUS = 10;
    private static final long AGGRO_DURATION_MS = 600_000L;   // 10 minutes
    private WorldPoint aggroAnchorA = null;
    private WorldPoint aggroAnchorB = null;
    private WorldPoint aggroLastLoc = null;
    private long       aggroStartMs = 0;
    private boolean    aggroKnown   = false;

    // Plugin v2.22 — Set once an AggressionTimer infobox has been seen this
    // login. RuneLite culls that infobox the moment it expires, so without
    // this flag a missing infobox is ambiguous between "timer ran out" and
    // "the NPC Aggression Timer plugin is not enabled".
    private boolean    aggroSawRlTimer = false;

    // Plugin v2.22 — Emitted when the whole scene block is switched off, so
    // consumers still get an unambiguous answer instead of missing keys.
    private static final String SCENE_DISABLED_BLOCK = "scene_enabled=false\n";

    private static final DateTimeFormatter TS_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Provides
    GEVisualAidConfig provideConfig(ConfigManager cm)
    {
        return cm.getConfig(GEVisualAidConfig.class);
    }

    // -----------------------------------------------------------------------
    // Start / Stop
    // -----------------------------------------------------------------------
    @Override
    protected void startUp()
    {
        log.info("GEVisualAid v{} starting up", PLUGIN_OUTPUT_VERSION);

        // 2.129 - WARM THE NPC TABLE OFF THE CLIENT THREAD. Josh, agreeing to
        // it: "as long as it wont slow down the plugin im happy to add them".
        // MEASURED, cold: the parse is 146ms and a lookup afterwards is 137ns.
        // 137ns a tick is nothing; 146ms inside onGameTick is a quarter of a
        // game tick stalled, and it would land on the first attack of the
        // session - the worst possible moment. So it is parsed HERE, on a
        // daemon thread.
        //
        // This is safe off the client thread precisely because it touches
        // NOTHING in the client: it is a bundled resource, no scene, no
        // widgets, no varbits. ensureLoaded() is synchronised and remembers
        // its outcome, so if an attack somehow beats the warm-up the client
        // thread simply waits for the same single parse instead of doing a
        // second one.
        //
        // Gated on the setting, so a flipping client never opens the file -
        // which is the whole reason the setting exists.
        try
        {
            if (config.npcStyleDataEnabled())
            {
                Thread warm = new Thread(NpcStyleData::ensureLoaded, "gevisualaid-npcdata");
                warm.setDaemon(true);
                warm.start();
            }
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid npc_data warm-up skipped: {}", t.getMessage());
        }

        // 2.132 - READ THE ATTACK CATALOGUE BACK. Without this the file would
        // be overwritten by each session's own observations instead of added
        // to, which is the one thing it exists not to do. Off the client
        // thread for the same reason as above, and NpcAttackLog.load is
        // idempotent so a slow read cannot be done twice.
        try
        {
            if (attLogOn())
            {
                final java.io.File f = attLogFile();
                Thread warm = new Thread(() -> NpcAttackLog.load(f),
                                         "gevisualaid-attacklog-load");
                warm.setDaemon(true);
                warm.start();
            }
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid attack catalogue load skipped: {}", t.getMessage());
        }
        // 2.127 - registered unconditionally, not behind holdGroundEnabled. The
        // listener only ever sets a boolean, and the gate lives in
        // onMenuOptionClicked - so ticking the setting takes effect at once
        // instead of needing the plugin cycled, and no restart can leave the
        // key dead while the box reads on.
        holdGroundListener = new HotkeyListener(() -> config.holdGroundHotkey())
        {
            @Override public void hotkeyPressed()  { holdGroundDown = true;  }
            @Override public void hotkeyReleased() { holdGroundDown = false; }
        };
        keyManager.registerKeyListener(holdGroundListener);
        for (int i = 0; i < 8; i++)  slots[i]          = new SlotState();
        for (int i = 0; i < 28; i++) inventorySlots[i]  = new InventorySlot();
        session.load();
        bondTracker.load();
        // 2.108e: SEED THE OFFLINE BLOCK. A plugin that starts while the
        // client is already sitting at the login screen gets no
        // GameStateChanged - the transition happened before it subscribed -
        // and no GameTick either, so neither caller of
        // updateSpellbookAndSlayer ever runs and the feed reads
        // "no_reading_yet" indefinitely. True, but weaker than the truth
        // available: we know we are not logged in, so say offline.
        // The 2.96 loadout seed exists for the same reason, one event
        // earlier. Safe from the Swing thread startUp runs on, because the
        // offline branch makes no client calls at all - it returns a literal.
        updateSpellbookAndSlayer(false);
        overlayManager.add(overlay);
        linkToCopilot();
        linkToApm();
        startHttpServer();

        BufferedImage icon = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = icon.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(0, 200, 255));
        g.fillOval(1, 5, 14, 7);
        g.setColor(new Color(0, 80, 140));
        g.fillOval(5, 6, 6, 5);
        g.setColor(Color.WHITE);
        g.fillOval(7, 7, 2, 2);
        g.dispose();

        navButton = NavigationButton.builder()
                .tooltip("GE Visual Aid v" + PLUGIN_OUTPUT_VERSION)
                .icon(icon)
                .priority(10)
                .panel(panel)
                .build();

        clientToolbar.addNavigation(navButton);
        panel.setOnReset(() -> { session.reset(); refreshSessionPanel(); });
        panel.setOnResetBonds(() ->
        {
            bondTracker.reset();
            panel.updateBonds(0, 0, 0, bondTracker);
        });
        // Populate bond panel with persisted values on startup
        panel.updateBonds(bondTracker.getBondCount(),
                bondTracker.getBondTotalGp(),
                bondTracker.getBondLastGp(),
                bondTracker);
        // Seed lastGameState so the first .txt write reflects the current
        // client state even before any GameStateChanged event fires.
        try { lastGameState = client.getGameState(); } catch (Throwable t) { /* keep UNKNOWN */ }

        // Plugin v2.4 — Schedule a 1Hz idle-write task that runs on a
        // dedicated thread, independent of any RuneLite event loop. While
        // LOGGED_IN it returns immediately (GameTick already handles
        // in-game writes). When not LOGGED_IN it writes the idle snapshot
        // so the .txt timestamp keeps ticking, preventing AHK consumers
        // from flipping their staleness gates during long off-game windows
        // (logout, login screen, disconnect, hopping, authenticator).
        try
        {
            idleWriteScheduler = Executors.newSingleThreadScheduledExecutor(r ->
            {
                Thread t = new Thread(r, "GEVisualAid-IdleWriter");
                t.setDaemon(true);
                return t;
            });
            idleWriteTask = idleWriteScheduler.scheduleAtFixedRate(() ->
            {
                try
                {
                    GameState gs = lastGameState;
                    if (gs == GameState.LOGGED_IN || gs == GameState.LOADING)
                    {
                        return;  // GameTick handles in-game writes
                    }
                    writeLoggedOut();
                }
                catch (Throwable t)
                {
                    log.warn("GEVisualAid idle-write task error: {}", t.getMessage());
                }
            }, 1000, 1000, TimeUnit.MILLISECONDS);
            log.info("GEVisualAid v2.4 idle-write scheduler started (1Hz)");
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid could not start idle-write scheduler: {}", t.getMessage());
        }

        writeIdle();
    }

    @Override
    protected void shutDown()
    {
        // 2.132 - FLUSH THE CATALOGUE FIRST, and SYNCHRONOUSLY. Up to 30s of
        // observations are sitting in memory; handing them to a daemon thread
        // here races the JVM shutting down, and the whole value of the file is
        // that it accumulates. Everything else in this method can wait.
        attLogFlush(true);

        // 2.127 - unregister FIRST and clear the flag. A listener left attached
        // to a stopped plugin keeps writing holdGroundDown, and a flag left
        // true with nothing to clear it would suppress "Walk here" for the rest
        // of the session with no way to tell why. Clearing it is the fail-open
        // half of the design.
        try { if (holdGroundListener != null) keyManager.unregisterKeyListener(holdGroundListener); }
        catch (Exception ignored) { }
        holdGroundDown = false;
        // Plugin v2.4 — Stop the idle-write scheduler cleanly so the
        // daemon thread doesn't outlive the plugin being disabled.
        try
        {
            if (idleWriteTask != null)
            {
                idleWriteTask.cancel(false);
                idleWriteTask = null;
            }
            if (idleWriteScheduler != null)
            {
                idleWriteScheduler.shutdown();
                idleWriteScheduler = null;
            }
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid idle-write scheduler shutdown error: {}", t.getMessage());
        }

        // Plugin v2.13 — Stop the HTTP server cleanly.
        stopHttpServer();

        overlayManager.remove(overlay);
        clientToolbar.removeNavigation(navButton);
        overlay.clearHighlight();
        session.save();
        bondTracker.save();
        writeIdle();
        suggestionManager            = null;
        accountStatusManager         = null;
        suggestionPreferencesManager = null;
        copilotPlugin                = null;
        copilotPrefsField            = null;
        copilotPrefsOuterField       = null;   // 2.140
        copilotPrefsRoute            = "not_linked";
        copilotPrefsRetryTicks       = 0;
        copilotProfitHolderField     = null;   // 2.144
        copilotProfitField           = null;
        copilotProfitRoute           = "not_linked";
        copilotProfitRetryTicks      = 0;
        copilotProfitWarned          = false;
        copilotPrefsWarned           = false;
        apmPlugin                    = null;
        profitCalculator             = null;
    }

    // -----------------------------------------------------------------------
    // -----------------------------------------------------------------------
    // 2.127 — HOLD YOUR GROUND: cancel a "Walk here" while the key is held
    // -----------------------------------------------------------------------
    //
    // The skiller clicks where an NPC was read a moment ago. If it has stepped
    // away, the menu under the cursor is "Walk here" on bare floor, so the
    // character walks off instead of attacking. The click cannot be made more
    // accurate - what is needed is for a MISS to do nothing. The skiller holds
    // the key across its attack click and releases it after, so every other
    // click in the session is untouched.
    //
    // THREE GATES, CHEAPEST FIRST, and the order matters: this runs on every
    // single menu click in the game, so the common case must cost one boolean
    // read. holdGroundDown is false almost always.
    //
    // IT MATCHES THE OPTION TEXT, NOT A MenuAction CONSTANT. "Walk here" is
    // what the client puts in the menu for a walk, and MenuAction constants
    // move between RuneLite versions - the no-lookup-table rule. The compare is
    // case-insensitive and trimmed because the option is display text, not an
    // identifier.
    //
    // WHAT IT DELIBERATELY DOES NOT DO: it never consumes anything but a walk.
    // An Attack, a Take, a Use, a bank click - all pass through untouched even
    // with the key down, so holding it cannot break an interaction. The only
    // thing suppressed is the one thing we never want from a missed click.
    @Subscribe
    public void onMenuOptionClicked(MenuOptionClicked event)
    {
        if (!holdGroundDown)                 return;   // the usual case
        if (!config.holdGroundEnabled())     return;
        if (config.holdGroundHotkey() == null
            || config.holdGroundHotkey().equals(Keybind.NOT_SET)) return;

        String opt = event.getMenuOption();
        if (opt == null) return;
        if (!"walk here".equals(opt.trim().toLowerCase())) return;

        event.consume();
        holdGroundBlocks++;
        holdGroundLastMs = System.currentTimeMillis();
    }

    /** 2.127 — counters, so a block is VISIBLE instead of a click that did
     *  nothing for no stated reason. Published on /state beside the key state:
     *  "it did nothing" and "we cancelled it" look identical in the game and
     *  need opposite repairs. */
    private volatile int  holdGroundBlocks = 0;
    private volatile long holdGroundLastMs = 0L;

    int  holdGroundBlockCount() { return holdGroundBlocks; }
    long holdGroundLastBlockMs() { return holdGroundLastMs; }

    // Game state change
    // -----------------------------------------------------------------------
    @Subscribe
    public void onGameStateChanged(GameStateChanged event)
    {
        GameState gs = event.getGameState();
        lastGameState = gs;

        // Any non-LOGGED_IN, non-LOADING state means we're not playing.
        // Write a fresh idle/logged-out file IMMEDIATELY so the AHK side
        // sees the new game_state without waiting for the next GameTick
        // (GameTick stops firing when the connection drops, so without
        // this nudge the .txt would stay stale).
        // LOADING is excluded — it's a brief mid-login / world-swap state
        // and treating it as logged-out would cause flicker. lastGameState
        // is still updated so the next tick reports the LOADING value.
        if (gs != GameState.LOGGED_IN && gs != GameState.LOADING)
        {
            overlay.clearHighlight();
            // 2.96: re-arm the loadout seed and stop serving the old one. A
            // cached inventory outlives the session that produced it, and a
            // gear list from the last character is worse than none.
            loadoutSeeded = false;
            loadoutBlock  = "loadout_online=false\nloadout_state=offline\n";
            // V2.21: drop the cached scene geometry before writing, so the
            // payload never carries screen pixels from before the logout.
            // Aggression anchors are unknowable after a login, so clear them.
            aggroReset();
            // 2.86: the motherlode tile maps describe a scene that is gone.
            // Left in place they would keep reporting struts as unbroken.
            mlmReset();
            // 2.108d: AND THE SAME FOR SLAYER - the fourth thing on this list
            // to be caught by it. updateSpellbookAndSlayer runs from
            // updateSceneState, which runs from onGameTick, and GameTick
            // STOPS FIRING WHEN LOGGED OUT (2.3/2.4). So the careful offline
            // branch - slayer_count=-1 rather than a confident 0 - was
            // unreachable on the only path that reaches it, and the block
            // simply froze: observed live at the login screen reporting
            // "slayer_state=active, Gargoyles, 109 left". Writing a correct
            // offline branch is worth nothing if nothing calls it.
            updateSpellbookAndSlayer(false);
            try
            {
                sceneStateBlock = config.sceneTrackingEnabled()
                        ? buildSceneBlock(false) : SCENE_DISABLED_BLOCK;
            }
            catch (Throwable ignored) { sceneStateBlock = SCENE_DISABLED_BLOCK; }
            sceneStateMs    = System.currentTimeMillis();
            writeLoggedOut();
        }
    }

    // -----------------------------------------------------------------------
    // System chat capture — feeds last_system_message in the .txt output
    // so the AHK side can detect update countdowns, disconnect notices,
    // welcome banners, ban/mute warnings, etc. without scanning the chat
    // box visually. Filter to system-y message types only (no player chat).
    // -----------------------------------------------------------------------
    @Subscribe
    public void onChatMessage(ChatMessage event)
    {
        ChatMessageType type = event.getType();
        if (type == ChatMessageType.GAMEMESSAGE
                || type == ChatMessageType.ENGINE
                || type == ChatMessageType.WELCOME
                || type == ChatMessageType.BROADCAST
                || type == ChatMessageType.LOGINLOGOUTNOTIFICATION)
        {
            String msg = event.getMessage();
            if (msg != null && !msg.isEmpty())
            {
                // Strip newlines so it stays on a single .txt line, and
                // strip RuneScape <col=...> markup for clean consumption.
                String clean = msg.replaceAll("<[^>]+>", "")
                        .replace('\n', ' ')
                        .replace('\r', ' ');
                if (clean.length() > 400) clean = clean.substring(0, 400);
                lastSystemMessage   = clean;
                lastSystemMessageMs = System.currentTimeMillis();
            }
        }

        // 2.108: THE SUPERIOR SPAWN HAS NO OTHER SIGNAL. No varbit fires and
        // the NPC is just another spawn until this line arrives, so RuneLite's
        // own Slayer plugin detects it exactly this way. SPAM is included
        // beside GAMEMESSAGE because which of the two carries it depends on
        // the player's chat filter, and testing only one would work on one
        // account and silently never fire on another.
        if (type == ChatMessageType.GAMEMESSAGE || type == ChatMessageType.SPAM)
        {
            String m = event.getMessage();
            if (m != null && m.contains(SL_SUPERIOR_CHAT))
            {
                slSuperior   = "appeared";
                slSuperiorMs = System.currentTimeMillis();
            }
        }
    }

    // -----------------------------------------------------------------------
    // Item container tracking — inventory (93), bank (95), equipment (94)
    // -----------------------------------------------------------------------
    @Subscribe
    public void onItemContainerChanged(ItemContainerChanged event)
    {
        switch (event.getContainerId())
        {
            case 93: updateInventory(event.getItemContainer()); break;
            case 95: updateBank(event.getItemContainer());      break;
            case 94: updateEquipment(event.getItemContainer()); break;
        }
        // 2.96: the gear-swap picker reads the inventory and the worn slots,
        // and this is the client thread — the only place either is legible.
        if (event.getContainerId() == 93 || event.getContainerId() == 94)
            rebuildLoadout();
    }

    private void updateInventory(ItemContainer container)
    {
        if (container == null) return;
        Item[] items = container.getItems();
        long totalValue = 0;
        for (int i = 0; i < 28; i++)
        {
            InventorySlot slot = inventorySlots[i];
            if (i >= items.length || items[i].getId() <= 0)
            {
                slot.setItemId(-1);
                slot.setItemName("");
                slot.setQuantity(0);
                slot.setValueEach(0);
                continue;
            }
            Item item  = items[i];
            int  id    = item.getId();
            int  qty   = item.getQuantity();
            long price = itemManager.getItemPrice(id);   // long since RuneLite 1.13.0
            String name;
            try { name = itemManager.getItemComposition(id).getName(); }
            catch (Exception e) { name = "Unknown"; }
            slot.setItemId(id);
            slot.setItemName(name);
            slot.setQuantity(qty);
            slot.setValueEach(price);
            totalValue += price * qty;   // price is already long; qty promotes
        }
        inventoryValueGp = totalValue;
    }

    private void updateBank(ItemContainer container)
    {
        if (container == null) return;
        long totalValue = 0;
        for (Item item : container.getItems())
        {
            if (item.getId() <= 0) continue;
            totalValue += (long) itemManager.getItemPrice(item.getId()) * item.getQuantity();
        }
        bankValueGp = totalValue;
        // Set AFTER the sum, and only on a container we were actually handed.
        // From here a 0 is a real, observed, empty bank. (2.143)
        bankSeen = true;
    }

    private void updateEquipment(ItemContainer container)
    {
        if (container == null) return;
        long totalValue = 0;
        for (Item item : container.getItems())
        {
            if (item.getId() <= 0) continue;
            totalValue += (long) itemManager.getItemPrice(item.getId()) * item.getQuantity();
        }
        equipmentValueGp = totalValue;
    }

    // -----------------------------------------------------------------------
    // GrandExchangeOfferChanged
    // -----------------------------------------------------------------------
    @Subscribe
    public void onGrandExchangeOfferChanged(GrandExchangeOfferChanged event)
    {
        int                slotIndex  = event.getSlot();
        GrandExchangeOffer offer      = event.getOffer();
        SlotState          s          = slots[slotIndex];
        String             prevStatus = s.getStatus();

        s.setQuantityDone(offer.getQuantitySold());
        s.setQuantityTotal(offer.getTotalQuantity());
        s.setPriceEach(offer.getPrice());
        s.setLastChangedMs(System.currentTimeMillis());

        GrandExchangeOfferState state = offer.getState();

        if (offer.getItemId() > 0)
        {
            s.setItemId(offer.getItemId());
            try { s.setItemName(itemManager.getItemComposition(offer.getItemId()).getName()); }
            catch (Exception e) { s.setItemName("Unknown"); }
        }

        switch (state)
        {
            case BUYING: case BOUGHT:   s.setOfferType("buy");  break;
            case SELLING: case SOLD:    s.setOfferType("sell"); break;
            default: break;
        }

        switch (state)
        {
            case EMPTY:
                s.setStatus("empty");
                s.setItemId(-1); s.setItemName("");
                s.setQuantityDone(0); s.setQuantityTotal(0);
                s.setCopilotProfitGp(0);
                break;
            case BUYING:
                s.setStatus("buying");
                if (config.profitTrackingEnabled())
                    session.recordBuy(s.getItemId(), offer.getPrice());
                break;
            case BOUGHT:
                s.setStatus("complete");
                handleOfferComplete(slotIndex, s, prevStatus);
                break;
            case SELLING:
                s.setStatus("selling");
                // Re-apply any profit we already saw from the tooltip for this item
                s.setCopilotProfitGp(getCopilotProfit(s, slotIndex));   // 2.147: the SLOT TOTAL
                break;
            case SOLD:
                s.setStatus("complete");
                handleOfferComplete(slotIndex, s, prevStatus);
                break;
            case CANCELLED_BUY: case CANCELLED_SELL:
            s.setStatus("cancelled");
            s.setCopilotProfitGp(0);
            break;
        }

        panel.updateSlot(slotIndex, s.getStatus(), s.getItemName(),
                s.getQuantityDone(), s.getQuantityTotal());
        checkGEFull();
    }


    /**
     * Copilot's estimated profit PER ITEM for a selling slot, in raw GP.
     * 0 means "no answer", for any of the reasons copilotSlotProfitSource names.
     *
     * 2.144: WAS getProfitByItemName(itemName), WHICH COPILOT DELETED in the
     * same 2026-12-06 build that moved the ProfitCalculator itself. This field
     * is what the flipper's End-of-Day "Expected GE profit" Pushover adds up,
     * so it went from a figure to a row of zeros with nothing saying why.
     *
     * THE OBVIOUS REPLACEMENT IS A TRAP. calculateSlotProfit(int) is right
     * there and takes a slot index, but its bytecode ends
     * `... calculateProfitPerItem(...) * getTotalQuantity()` - it is a SLOT
     * TOTAL. Dropping it in here would have multiplied every figure by the
     * stack size and inflated the Pushover rather than fixing it, which is the
     * mislabel-rather-than-fail-loudly trap paid for in real money.
     *
     * calculateProfitPerItem(int, long) is the pre-multiplication value, is
     * present in BOTH the 05/12 and 06/12 jars - so there is no rollout
     * ordering problem - and resolves the buy price internally exactly as
     * calculateSlotProfit does. Verified by javap against the installed jars,
     * not from Copilot's source in incoming/ (2.99: the hub serves a different
     * build per client version, so only the jar says what exists).
     */
    /**
     * 2.147 — THE FIELD WAS ALWAYS A SLOT TOTAL, AND 2.145 QUIETLY MADE IT A
     * PER-ITEM MARGIN.
     *
     * Josh, 2026-12-08, reading the tracker's GE panel: *"Earlier this was
     * giving an expected of 1,2,3gp profit which was definitely incorrect for
     * thousands of runes etc."* He is right, and his screenshot proves it by
     * arithmetic — Gumps-Branch showed:
     *
     *     Wrath rune      3,869/25,000 @ 325          +4 GP
     *     Astral rune     5,000/25,000 @ 148          +3 GP
     *     Zulrah's scales     0/25,530 @ 122          +1 GP
     *     Gold ore       11,126/30,000 @ 126          +2 GP
     *     Tormented synapse   0/2 @ 31,445,259   -276.6K GP
     *     ----------------------------------------------------
     *     account header                        -276.6K GP
     *
     * The header is the SUM of those, so a per-rune margin of 4gp is being
     * added to a per-synapse margin of -276,600gp. That arithmetic is
     * meaningless, and the flipper's End-of-Day "Expected GE profit" Pushover
     * adds up the same numbers.
     *
     * WHAT 2.145 GOT RIGHT: Copilot's 2026-12-06 build really did delete
     * `getProfitByItemName`. Verified again here with javap against both
     * installed jars — present in the 05/12 build, gone from the 06/12 one.
     *
     * WHAT IT GOT WRONG IS THE SEMANTICS, and it is the whole bug. 2.145
     * rejected `calculateSlotProfit(int)` on the grounds that multiplying by
     * the stack size would "inflate" the figure. But the method it was
     * REPLACING ended exactly the same way — this plugin's own comment on
     * `buildCopilotPortfolioSplit` quotes Copilot's source:
     *
     *     return calculateProfitPerItem(...) * offer.getTotalQuantity();
     *
     * So the pre-2.145 value was a slot TOTAL. Swapping in the bare per-item
     * figure did not prevent an inflation; it introduced a hundred-fold
     * UNDERSTATEMENT, and every consumer — the panel, the per-account header,
     * the grand total and the EOD Pushover — still reads the field as a total.
     * A guard written against the wrong direction let the real fault straight
     * through.
     *
     * `calculateSlotProfit(int)` is therefore the correct replacement and it
     * restores the original meaning exactly. Measured from the bytecode of the
     * jar the client actually loads (2.99 — the hub serves a different build
     * per client version, so the jar and Copilot's source are two different
     * questions):
     *
     *   - it guards on `getOfferStatus()` first, so a BUY slot returns without
     *     computing — the same check this method used to hand-roll
     *   - it returns null when `portfolioUnitBuyPrice(itemId)` is null, i.e.
     *     the item is not tracked in the portfolio
     *   - it ends `calculateProfitPerItem(...) * getTotalQuantity()` → `lmul`
     *   - **it is present in BOTH the 05/12 and 06/12 jars**, so there is no
     *     rollout ordering problem, which was the other reason 2.145 gave
     *
     * USING COPILOT'S OWN ARITHMETIC IS THE POINT (2.104). Multiplying the
     * per-item value by our own `slot_N_total` here would be a second copy of
     * their maths and would drift the first time they change it — and it would
     * differ today, because they multiply by the offer's TOTAL quantity while
     * our SlotState also carries the part already traded.
     *
     * THE KNOWN ASYMMETRY IS KEPT DELIBERATELY, because it is what the field
     * has always meant: `getTotalQuantity()` is the whole offer including the
     * filled part, so a half-filled sell offer is over-counted relative to the
     * portfolio, which counts only what is still owned. That is Copilot's
     * arithmetic in Copilot's helper. `portfolio_ge_profit` remains the
     * post-tax valuation of the same holding and is the one to prefer for
     * totals; this is the asking-price view. **They must never be summed.**
     *
     * The per-item figure is not lost — it is published beside this as
     * `slot_N_copilot_profit_each`, so the margin per rune is still readable
     * without being mistaken for the slot's worth.
     */
    private long getCopilotProfit(SlotState s, int slotIndex)
    {
        if (profitCalculator == null)
        {
            copilotSlotProfitSource = "no_profitcalc:" + copilotProfitRoute;
            return 0;
        }
        if (s == null || s.getItemId() <= 0 || s.getPriceEach() <= 0) return 0;
        // 2.146: OFFLINE IS NOT "UNTRACKED", AND 2.145 SAID IT WAS. Observed on
        // two VMs sitting at the login screen: every selling slot reported
        // copilot_slot_profit_source=untracked_no_buy_price, which sends a
        // reader into Copilot's portfolio looking for a missing item when the
        // real answer is that nobody is logged in. Copilot's portfolio has no
        // buy prices while logged out, so the null branch below is reached for
        // a completely different reason and was borrowing its word.
        // portfolio_items_source has said "offline" since 2.144 - these two
        // fields describe the same client and must not disagree about it.
        if (client.getGameState() != GameState.LOGGED_IN)
        {
            copilotSlotProfitSource = "offline";
            return 0;
        }
        // A BUYING SLOT HAS NO SELL PROFIT, and Copilot's own calculateSlotProfit
        // checks the offer status before computing anything. Asked about a buy
        // slot, calculateProfitPerItem would answer with what you WOULD make
        // selling at the price you are buying at - a real-looking number for a
        // thing that has not happened. 0 is this field's documented value for a
        // buying slot and stays that way.
        // KEPT EVEN THOUGH calculateSlotProfit CHECKS IT TOO. Copilot returns a
        // bare null for a buy slot AND for an untracked item, so without this
        // the two collapse into one source string and need opposite repairs.
        if (!"sell".equals(s.getOfferType())) return 0;
        try
        {
            // Copilot's OWN slot total: offer-status guard, buy-price lookup
            // and the multiply by getTotalQuantity, all inside their helper.
            // Boxed deliberately - Method.invoke unboxes Integer->int, and the
            // wrong box throws IllegalArgumentException, which would read as
            // "Copilot changed again" rather than as our own bug.
            Object v = invoke(profitCalculator, "calculateSlotProfit",
                              Integer.valueOf(slotIndex));
            if (v == null)
            {
                // Null here means Copilot has no buy price for the item - it is
                // not tracked in the portfolio. A real answer, not a fault.
                copilotSlotProfitSource = "untracked_no_buy_price";
                return 0;
            }
            copilotSlotProfitSource = "calculateSlotProfit";
            return ((Number) v).longValue();
        }
        catch (Exception e)
        {
            copilotSlotProfitSource = "error:" + e.getClass().getSimpleName();
            log.debug("GEVisualAid: calculateSlotProfit({}) failed: {}",
                    slotIndex, e.getMessage());
            return 0;
        }
    }

    /**
     * 2.147 — the PER-ITEM margin, published beside the slot total.
     *
     * Not a second opinion on the same quantity: this is the number
     * `calculateSlotProfit` multiplies, so `_each * slot_N_total` is the total
     * on an untouched offer. It is here because "4gp a rune" is genuinely
     * useful and was the only thing the field said between 2.145 and 2.147 —
     * publishing it under its own name is what stops it being read as the
     * slot's worth again. Returns 0 on every path the total returns 0 on.
     */
    private long getCopilotProfitEach(SlotState s)
    {
        if (profitCalculator == null) return 0;
        if (s == null || s.getItemId() <= 0 || s.getPriceEach() <= 0) return 0;
        if (client.getGameState() != GameState.LOGGED_IN) return 0;
        if (!"sell".equals(s.getOfferType())) return 0;
        try
        {
            Object v = invoke(profitCalculator, "calculateProfitPerItem",
                              Integer.valueOf(s.getItemId()), Long.valueOf(s.getPriceEach()));
            return v == null ? 0 : ((Number) v).longValue();
        }
        catch (Exception e)
        {
            return 0;
        }
    }

    private void handleOfferComplete(int slotIndex, SlotState s, String prevStatus)
    {
        if ("complete".equals(prevStatus)) return;
        long profit = 0;
        if (config.profitTrackingEnabled() && "sell".equals(s.getOfferType()))
            profit = session.recordSell(s.getItemId(), s.getPriceEach(), s.getQuantityDone());

        // Track bond purchases (buy offers only; item ID checked inside)
        if ("buy".equals(s.getOfferType()))
        {
            bondTracker.onOfferComplete(s);
            panel.updateBonds(bondTracker.getBondCount(),
                    bondTracker.getBondTotalGp(),
                    bondTracker.getBondLastGp(),
                    bondTracker);
        }

        refreshSessionPanel();
        sound.playOfferComplete();
        discord.sendOfferComplete(s.getItemName(), s.getOfferType(),
                s.getQuantityDone(), s.getPriceEach(), profit);

        if (config.pushoverEnabled() && config.pushoverNotifyOfferComplete())
        {
            String msg = s.getOfferType() + " " + s.getItemName()
                    + " x" + s.getQuantityDone()
                    + " @ " + String.format("%,d", s.getPriceEach()) + "gp"
                    + (profit != 0 ? " | Profit: " + session.formatGp(profit) : "");
            pushover.send("Offer Complete", msg, false);
        }
    }

    private void checkGEFull()
    {
        if (!config.geFullAlertEnabled()) return;
        boolean full = true;
        for (SlotState s : slots)
            if ("empty".equals(s.getStatus())) { full = false; break; }
        if (full)
        {
            discord.sendGEFull();
            if (config.pushoverEnabled())
                pushover.send("GE Full", "All 8 slots are occupied.", false);
        }
    }

    private void refreshSessionPanel()
    {
        if (config.sessionSummaryEnabled())
            panel.updateSession(session.getTotalProfit(), session.getTotalFlips(),
                    session.getBestFlip(), session);
    }

    // -----------------------------------------------------------------------
    // Game tick
    // -----------------------------------------------------------------------
    // 2.131 — one row per attack animation played AT US by an NPC.
    //
    // Gated on the NPC interacting with the local player, so the rest of the
    // scene's idle animations never reach it. It records and never decides:
    // no animation id in this repo is mapped to a style, because that mapping
    // would be a per-monster table and nobody has measured one yet. The point
    // is to make measuring possible.
    @Subscribe
    public void onAnimationChanged(AnimationChanged event)
    {
        try
        {
            if (!config.attackStyleEnabled()) return;
            Actor a = event.getActor();
            if (!(a instanceof NPC)) return;
            if (a.getInteracting() != client.getLocalPlayer()) return;
            int anim = a.getAnimation();
            if (anim == -1) return;          // the attack ENDING, not starting

            NPC n = (NPC) a;
            int tick = -1;
            try { tick = client.getTickCount(); } catch (Throwable ignored) { }

            // The SAME animation re-reported on the same tick is one attack.
            int prev = (attSeenPos - 1 + ATT_SEEN_MAX) % ATT_SEEN_MAX;
            if (attSeenCount > 0 && attSeenAnim[prev] == anim && attSeenTick[prev] == tick)
                return;

            int d = -1;
            try
            {
                WorldPoint me = client.getLocalPlayer() == null
                        ? null : client.getLocalPlayer().getWorldLocation();
                WorldPoint w  = n.getWorldLocation();
                if (me != null && w != null) d = chebyshev(me, w);
            }
            catch (Throwable ignored) { }

            // 2.133 - the gap since this same NPC last animated at us.
            int nid = safeNpcId(n);
            int gap = -1;
            if (nid >= 0 && tick >= 0)
            {
                Integer last = attLastAnimTickByNpc.get(nid);
                if (last != null && last >= 0) gap = tick - last;
                attLastAnimTickByNpc.put(nid, tick);
                // A runaway stop: one entry per NPC ID ever seen attacking,
                // which is bounded in practice but not by anything here.
                if (attLastAnimTickByNpc.size() > 256) attLastAnimTickByNpc.clear();
            }

            int slot = attSeenPos;
            attSeenAnim[slot] = anim;
            attSeenTick[slot] = tick;
            attSeenProj[slot] = -1;          // stamped later if one follows
            attSeen[slot] = "tick=" + tick
                    + ",npc=" + sanitiseValue(n.getName() == null ? "" : n.getName())
                    + ",id=" + safeNpcId(n)
                    + ",anim=" + anim
                    + ",dist=" + d
                    + ",gap=" + gap
                    + ",gfx=" + safeActorGraphic(a)
                    + ",attackable=" + npcIsAttackable(n);
            attSeenPos   = (slot + 1) % ATT_SEEN_MAX;
            if (attSeenCount < ATT_SEEN_MAX) attSeenCount++;

            // 2.132 - and into the cumulative catalogue, which is the part
            // that survives a restart. Josh: "can I leave it running for all
            // NPCS and we just collate them over time?"
            if (attLogOn())
            {
                attSeenNpcId[slot] = safeNpcId(n);
                NpcAttackLog.record(safeNpcId(n), anim,
                        n.getName() == null ? "" : n.getName(), d, gap);
            }
        }
        catch (Throwable ignored) { }
    }

    private int safeActorGraphic(Actor a)
    {
        try { return a.getGraphic(); } catch (Throwable t) { return -1; }
    }

    // 2.134 — pair a projectile with the animation that launched it, BY ASKING
    // THE PROJECTILE WHO FIRED IT.
    //
    // 2.131 and 2.132 guessed: stamp it onto the newest row within two ticks.
    // That is only ever right with ONE attacker, and Josh's first Zulrah trip
    // proved it - his catalogue came back with
    //
    //   npc=Zulrah,anim=5069,proj=[1044, 1046, 2487, 2489]
    //
    // four projectile ids on one animation, because snakelings were firing at
    // the same time and every projectile landed on whichever NPC had animated
    // most recently. The rows looked authoritative and were cross-contaminated
    // nonsense - the mislabel-rather-than-fail trap, self-inflicted.
    //
    // Projectile.getSourceActor() has been there the whole time. Checked with
    // javap against runelite-api 1.13.4. A fact replaces the correlation:
    // there is no window to tune, no "newest row", and a crowd cannot confuse
    // it. The window and the proj_after_ticks field are gone with it, because
    // a number nobody needs is a number someone will later trust.
    private void attLinkProjectile(Projectile p, int projId, int tick)
    {
        if (attSeenCount == 0) return;

        int srcId = -1;
        String how = "";
        try
        {
            Actor src = p.getSourceActor();
            if (src instanceof NPC) { srcId = safeNpcId((NPC) src); how = "actor"; }
        }
        catch (Throwable ignored) { }

        // 2.135 — AND A SPATIAL FALLBACK, BECAUSE getSourceActor() IS OFTEN
        // NULL. Measured on Josh's second Zulrah trip, after 2.134 shipped:
        // every row came back with_proj=0, including Zulrah at dist 6-10 -
        // which she plainly was not meleeing him from. 2.134 traded a WRONG
        // pairing for NO pairing and called that safe; it is not, it is the
        // same data loss wearing a humbler face.
        //
        // getSourcePoint() gives the tile the projectile left from, so the
        // source can be found by POSITION. That is still a correlation, but a
        // spatial one, and it separates Zulrah from the snakelings beside her
        // where "most recent animation" could not.
        //
        // EXACTLY ONE CANDIDATE OR NOTHING. Two NPCs overlapping the source
        // tile is genuine ambiguity and guessing between them is how 2.134's
        // rows got contaminated in the first place.
        if (srcId < 0)
        {
            try
            {
                WorldPoint sp = p.getSourcePoint();
                WorldView wv = client.getTopLevelWorldView();
                if (sp != null && wv != null)
                {
                    int found = -1, matches = 0;
                    for (NPC n : wv.npcs())
                    {
                        if (n == null) continue;
                        WorldPoint w = n.getWorldLocation();
                        if (w == null || w.getPlane() != sp.getPlane()) continue;
                        // A LARGE NPC OCCUPIES A FOOTPRINT, NOT A TILE.
                        // getWorldLocation() is its south-west corner, and
                        // Zulrah is 3x3 - so an exact tile match would never
                        // find her and this fallback would be dead code for
                        // every boss that matters.
                        int size = 1;
                        try
                        {
                            NPCComposition c = npcComp(n);
                            if (c != null && c.getSize() > 0) size = c.getSize();
                        }
                        catch (Throwable ignored2) { }
                        int dx = sp.getX() - w.getX();
                        int dy = sp.getY() - w.getY();
                        if (dx < 0 || dy < 0 || dx >= size || dy >= size) continue;
                        matches++;
                        found = safeNpcId(n);
                    }
                    if (matches == 1 && found >= 0) { srcId = found; how = "source_tile"; }
                    else if (matches > 1) attProjAmbiguous++;
                }
            }
            catch (Throwable ignored) { }
        }

        // STILL NOTHING, STILL NO PAIRING - but counted and PUBLISHED now, so
        // "no projectile" can be told from "a projectile nobody could place".
        // 2.134 counted this and never emitted it, which is how a whole Zulrah
        // trip read as melee-only without anything saying otherwise.
        if (srcId < 0) { attProjUnsourced++; return; }
        attProjPaired++;

        // The most recent animation BY THAT NPC, searched back through the
        // ring rather than assuming it is the newest entry.
        for (int i = 0; i < attSeenCount; i++)
        {
            int ix = (attSeenPos - 1 - i + 2 * ATT_SEEN_MAX) % ATT_SEEN_MAX;
            if (attSeenNpcId[ix] != srcId) continue;
            if (attSeenProj[ix] != -1) return;        // already paired
            if (tick >= 0 && attSeenTick[ix] >= 0 && tick - attSeenTick[ix] > 4)
                return;                              // its last animation is stale
            attSeenProj[ix] = projId;
            // 2.136 — NAME IT WHEN THE PROJECTILE BELONGS TO A DIFFERENT BOSS.
            //
            // Josh, 2026-10-28: "I have that projectile override, so i make
            // her look like leviathan magic or range!" - and that is why 2489
            // (Leviathan, in our table) turned up under Zulrah. Read out of
            // Loze-Put-projectile-override's own source rather than guessed:
            // it CREATES A NEW PROJECTILE with the override id, adds it to the
            // client's list, and hides the original with setEndCycle(0). Both
            // exist for a moment, so this handler can legitimately record
            // either id depending on event order.
            //
            // His own mappings keep magic as magic, so his readings are sound.
            // But the plugin does not require that: re-skin a magic attack as
            // a ranged one and ProjectileStyles would answer RANGED for it,
            // and auto-pray would pray the wrong overhead with total
            // confidence. That is a mislabel, which is the failure this repo
            // refuses to ship silently.
            //
            // So the mismatch is NAMED and nothing is changed by it. The id
            // may be a re-skin, or a genuinely shared id, and this cannot tell
            // those apart - which is exactly why it reports instead of acting.
            String pb = ProjectileStyles.bossOf(projId);
            String mism = "";
            if (pb != null && !pb.isEmpty())
            {
                String an = attSeen[ix];
                // The attacker's name is already in the row; compare on it
                // rather than re-deriving who is attacking, which could have
                // moved on since the animation was recorded.
                if (an != null && !an.contains(",npc=" + pb + ","))
                {
                    mism = ",proj_boss=" + pb + ",proj_boss_mismatch=true";
                    attProjBossMismatch++;
                }
            }
            attSeen[ix] = attSeen[ix] + ",proj=" + projId + ",proj_src=" + how + mism;
            if (attLogOn())
                NpcAttackLog.recordProjectile(srcId, attSeenAnim[ix], projId);
            return;
        }
    }

    // 2.132 - the catalogue needs BOTH switches. The attack-style box is what
    // produces the observations at all; this one is what writes a file. A
    // feature that writes to disk because an unrelated setting is on is the
    // trap this repo keeps recording.
    private boolean attLogOn()
    {
        try { return config.attackStyleEnabled() && config.npcAttackLogEnabled(); }
        catch (Throwable t) { return false; }
    }

    // The file, beside motherlode_log.txt and resolved the same way.
    private java.io.File attLogFile()
    {
        try
        {
            String folder = config.outputFolder();
            if (folder == null || folder.trim().isEmpty()) return null;
            if (!folder.endsWith("\\") && !folder.endsWith("/")) folder += "\\";
            java.io.File dir = new java.io.File(folder);
            if (!dir.exists()) dir.mkdirs();
            return new java.io.File(dir, NpcAttackLog.fileName());
        }
        catch (Throwable t) { return null; }
    }

    /**
     * Flush at most every ATT_LOG_FLUSH_MS, and OFF THE CLIENT THREAD.
     *
     * The snapshot is taken under the catalogue's own lock (cheap, in memory)
     * and the disk write happens on a daemon thread, so a slow or contended
     * filesystem can never stall a game tick. Same reasoning as warming
     * npc_data off the client thread: nothing here needs the client.
     */
    private void attLogFlush(boolean force)
    {
        try
        {
            if (!attLogOn()) return;
            long now = System.currentTimeMillis();
            if (!force && now - attLogFlushedMs < ATT_LOG_FLUSH_MS) return;
            attLogFlushedMs = now;
            final String body = NpcAttackLog.snapshotIfDirty();
            if (body == null) return;                 // nothing changed
            final java.io.File f = attLogFile();
            if (f == null) return;
            if (force)
            {
                NpcAttackLog.write(f, body);          // shutdown: must land now
                return;
            }
            Thread t = new Thread(() -> NpcAttackLog.write(f, body),
                                  "gevisualaid-attacklog");
            t.setDaemon(true);
            t.start();
        }
        catch (Throwable ignored) { }
    }

    @Subscribe
    public void onProjectileMoved(ProjectileMoved event)
    {
        // V2.48: only projectiles aimed at the local player matter here. A
        // projectile fires once per attack but moves every tick, so the
        // start cycle is used to count distinct attacks rather than frames.
        try
        {
            Projectile p = event.getProjectile();
            if (p == null || client.getLocalPlayer() == null) return;
            if (p.getInteracting() != client.getLocalPlayer()) return;
            if (p.getRemainingCycles() <= 0) return;

            int id = p.getId();
            long now = System.currentTimeMillis();
            if (id != attLastProjectile || now - attLastProjectileMs > 1200)
                attProjectileCount++;
            attLastProjectile   = id;
            attLastProjectileMs = now;
            // 2.128: how many ticks of flight are left. The event fires every
            // tick while the projectile travels, so this counts DOWN and is
            // the only thing in the feed that separates "about to land" from
            // "just launched". A prayer switch that arrives after the hit is
            // a wasted click, and without this number a consumer cannot tell
            // which it is about to make.
            attLastProjectileCycles = p.getRemainingCycles();

            // 2.131 - pair it with the animation that launched it. The event
            // fires every tick while it travels, so this is called many times
            // per projectile; attLinkProjectile's own guards are what make
            // that safe - it stamps only a row that has no projectile yet and
            // only within two ticks of it. A "first sight" flag here on the
            // projectile ID would have been WRONG, because a boss reusing the
            // same projectile for its next attack would then never pair.
            int tick = -1;
            try { tick = client.getTickCount(); } catch (Throwable ignored2) { }
            attLinkProjectile(p, id, tick);
        }
        catch (Throwable ignored) { }
    }

    @Subscribe
    public void onGameTick(GameTick tick)
    {
        // 2.85: BEFORE the scene work, and before the copilot gate below,
        // which can return early. This is the moment the client processed a
        // server tick; every line after it is latency this plugin has added,
        // and a tick stamp taken after updateSceneState() would carry that
        // latency silently into every consumer's timing.
        stampGameTick();

        // V2.21: FIRST, and outside the copilot gate — the scene/camera block
        // must keep refreshing even when Flipping Copilot is not linked, and
        // it must be computed here because this is the client thread.
        updateSceneState();

        // 2.137: the merged entity-set strings - INCLUDING the widget list -
        // are rebuilt here unconditionally.
        //
        // rebuildEntitySets() had exactly ONE caller and it was inside
        // buildSceneBlock, so with Scene & Tiles switched off esWidgets stayed
        // "" for ever. /widgets then reported "the widget list is EMPTY. Put
        // ids in the Widgets setting" on a machine with 2029 characters of ids
        // configured - measured on Gumps-Credit, 2026-10-29 - and sent the
        // reader off to type in what was already there. It could not even have
        // meant what it said: with a genuinely empty list the built-in
        // high_alch and inv_1..28 alone would make esWidgets non-empty.
        //
        // AFTER updateSceneState, not before. 2.137 first put it above, with a
        // comment claiming that below it the merged filters would be "a tick
        // stale every tick" - WRONG, because buildSceneBlock calls this itself
        // before its own appenders, so the scene path is never stale either
        // way. The only thing this call exists for is the scene-OFF path, which
        // does not care where in the tick it runs. Meanwhile putting it above
        // pushed work between stampGameTick() and the scene work and turned
        // test_tick_toggle red - correctly. The tick stamp is the moment the
        // client processed a server tick and nothing belongs in front of the
        // scene build but that stamp.
        //
        // NOT guarded on a spec string. 2.65 tried that, left the sets' own
        // filter text out of the spec, and edits and deletions silently never
        // took effect; 2.70 made the assignment unconditional for the same
        // reason. Guard only things whose staleness is harmless.
        try { rebuildEntitySets(); } catch (Throwable ignored) { }

        // 2.139: AND NOW THE WIDGET GEOMETRY, OUT OF THE SCENE BUILD ALTOGETHER.
        //
        // 2.137 fixed the LIST (esWidgets stayed "" with Scene & Tiles off, so
        // /widgets told a machine with 2029 characters of ids configured that
        // its list was empty) and it made the remaining blank say why. It did
        // not fix the blank itself: appendWidgets was still called only from
        // inside buildSceneBlock, which returns early on the scene gate. So on
        // a VM with Scene & Tiles off, no widget rectangle was ever measured,
        // however many ids were configured and however long anyone waited.
        //
        // NOTHING IN appendWidgets READS THE SCENE. It reads getWidget() and
        // getBounds() plus the canvas origin and DPI transform — client-thread
        // work, not scene work. The coupling was incidental: it sat in that
        // function because that was the one place already running on the client
        // thread with the canvas maths to hand. Same shape as 2.108's spellbook
        // and slayer fields, hoisted above the same gate for the same reason:
        // gating something on a toggle that has nothing to do with it makes it
        // vanish for a reason nobody can find.
        //
        // AFTER rebuildEntitySets, not before, so esWidgets is this tick's list
        // and not last tick's — and after updateSceneState, because 2.138
        // established that nothing belongs between stampGameTick() and the
        // scene build but the stamp itself.
        //
        // Self-guarded. A throw in the widget path must not stop the Copilot
        // work below it, which is the half that makes money.
        try { updateWidgetState(); } catch (Throwable ignored) { }

        if (suggestionManager == null)
        {
            linkToCopilot();
            if (suggestionManager == null)
            {
                panel.setDisconnected();
                overlay.clearHighlight();
                writeError("copilot_not_found");
                return;
            }
        }

        // 2.92: AFTER the gate above, deliberately. That gate only re-links when
        // suggestionManager is null, and the preferences manager has its own
        // lifetime — it arrives at login, long after suggestionManager exists.
        // See refreshCopilotPreferences().
        refreshCopilotPreferences();

        // 2.144: and the ProfitCalculator, for the same reason in the same
        // place. The gate above shut for the session before Copilot's 06/12
        // update had even been downloaded, so without this the holds stayed
        // blank until RuneLite was restarted — which nobody knew to do, because
        // the feed blamed Copilot for being absent.
        refreshCopilotProfitCalculator();

        // 2.96: one-shot seed per login. ItemContainerChanged covers every
        // moment the inventory or worn slots DIFFER, but a plugin enabled
        // mid-session sees no change until something moves, and until then
        // /loadout would answer "no reading yet" beside a full inventory.
        if (!loadoutSeeded)
        {
            loadoutSeeded = true;
            rebuildLoadout();
        }

        checkStuckOffers();

        try { resolveAndWrite(); }
        catch (Exception e)
        {
            // V2.19: full stack trace (was e.getMessage() only), and ALWAYS
            // still write — a throw here used to leave the .txt frozen, which
            // the AHK script reads as authoritative and hangs on.
            log.warn("GEVisualAid resolve error", e);
            writeResolveFailureState(e);
        }

        // 2.102: the offer-price hunt. AFTER resolveAndWrite so the scan uses
        // THIS tick's suggested price. Client thread; offer screen only.
        rebuildGeOfferDump(geOfferScreenNow(), lastSuggestedPrice);
    }

    // V2.19: Last-resort state write. Called when resolveAndWrite() throws, so
    // the state file NEVER freezes — a frozen file is indistinguishable from a
    // hung plugin to the AHK script, which then sits inert until the account
    // disconnects. Each section is rebuilt independently and guarded, so one
    // broken section cannot suppress the rest.
    private void writeResolveFailureState(Exception cause)
    {
        String ui = "", slotStr = "", invStr = "";
        try { ui      = buildUiState();        } catch (Exception ignored) { }
        try { slotStr = buildSlotState();      } catch (Exception ignored) { }
        try { invStr  = buildInventoryState(); } catch (Exception ignored) { }

        try
        {
            overlay.clearHighlight();
            panel.updateStatus("idle", "", false, false);
        }
        catch (Exception ignored) { }

        String msg = (cause == null)
                ? "unknown"
                : cause.getClass().getSimpleName() + ": " + String.valueOf(cause.getMessage());
        msg = msg.replace('\n', ' ').replace('\r', ' ');

        try { writeRaw(ui + slotStr + invStr + idleFields() + "resolve_error=" + msg + "\n"); }
        catch (Exception ignored) { }
    }

    // 2.85 - stamp the game clock. Called first thing in onGameTick.
    //
    // getTickCount() is wrapped because a throw here would be the worst
    // possible one: it happens before updateSceneState(), so it would take the
    // whole scene block down with it and freeze the .txt - the exact failure
    // 2.19 exists to prevent.
    private void stampGameTick()
    {
        long      now  = System.currentTimeMillis();
        TickStamp prev = lastTick;
        long      gap  = (prev == null) ? -1 : (now - prev.ms);

        int t = -1;
        try { t = client.getTickCount(); } catch (Throwable ignored) { }

        lastTick = new TickStamp(t, now, gap);

        // The first tick after a login has no meaningful gap - the one before
        // it was however long ago the last session ended - so it is not
        // recorded. An interval history with a 40-minute entry in it would
        // ruin every statistic taken from it.
        if (gap > 0 && gap < 60_000)
        {
            synchronized (tickLock)
            {
                tickIntervals[tickIntervalPos] = gap;
                tickIntervalPos = (tickIntervalPos + 1) % TICK_HIST;
                if (tickIntervalCount < TICK_HIST) tickIntervalCount++;
            }
        }
    }

    // 2.85 - the tick fields carried by /state and the .txt.
    //
    // Deliberately NO age field here. This string is built once per tick and
    // then cached and handed to every /state read and every .txt write, so an
    // age baked into it would freeze at whatever it was when the string was
    // made and read as fresh forever. An age is only honest if it is computed
    // at the moment it is asked for, which is what /tick does. game_tick_ms is
    // an absolute fact and has no such problem - a reader can subtract it from
    // its own clock and get the right answer at any distance.
    private String buildGameTickState()
    {
        TickStamp s = lastTick;
        if (s == null)
            return "game_tick=-1\ngame_tick_ms=0\ngame_tick_interval_ms=-1\n";
        return "game_tick=" + s.tick + "\n"
                + "game_tick_ms=" + s.ms + "\n"
                + "game_tick_interval_ms=" + s.intervalMs + "\n";
    }

    // 2.99 - WHICH RUNELITE THIS IS, AND THEREFORE WHICH PLUGIN-HUB JARS IT ATE.
    //
    // THE PLUGIN HUB IS KEYED ON THE CLIENT VERSION. repo.runelite.net serves
    // manifest/<version>_lite.js, and the jar hash inside it DIFFERS per
    // version - read live from the hub on 2026-09-30:
    //     1.13.1  -> flipping-copilot c8dbb515   built that day, 14:14 UTC
    //     1.13.0  -> flipping-copilot 7452e32c   built two days earlier
    //     1.12.39 -> flipping-copilot 755ec983   built sixteen days earlier
    // So a client one release behind quietly loads a DIFFERENT third-party
    // plugin. Nothing errors: it loads, it logs in, it still suggests a price
    // - and the half of it that the day's game update moved does not work.
    // Josh's desktop on the Jagex launcher (1.13.1) had the blue price /
    // quantity / confirm highlights; all three VMs and the IntelliJ dev client
    // did not, and no log on any machine mentioned a version at all. This is
    // the mislabel-rather-than-fail-loudly trap wearing somebody else's plugin.
    //
    // `gradlew run` picks the client with `latest.release`, and Gradle caches
    // a dynamic version for 24 HOURS by default - so a dev client keeps
    // launching yesterday's RuneLite for a day after a release. build.gradle
    // now caches it for ten minutes. launch.bat's compile fallback can also
    // put a VM on 1.12.39 on purpose, which is the same trap with a reason.
    //
    // runelite_pluginhub_version IS THE FIELD THAT PICKS THE JAR. It equals
    // the client version on a release build, but it is the one to compare
    // across machines, because it is the one the hub is keyed on.
    // runelite_launcher_version is `none` under `gradlew run` and a number
    // under the Jagex launcher - the cheapest way to tell a dev client from a
    // real one without leaving the feed.
    //
    // NOT CACHED, deliberately. These are three property reads and a concat,
    // which is not an expensive rebuild, and this repo has been bitten twice
    // by a guard on something that turned out to change underneath it.
    private String buildClientVersionState()
    {
        try
        {
            return "runelite_version=" + verOrElse(RuneLiteProperties.getVersion(), "unknown") + "\n"
                    + "runelite_pluginhub_version=" + verOrElse(RuneLiteProperties.getPluginHubVersion(), "unknown") + "\n"
                    + "runelite_launcher_version=" + verOrElse(RuneLiteProperties.getLauncherVersion(), "none") + "\n";
        }
        catch (Throwable t)
        {
            // A distinct word per way of having nothing, per the rule: absent
            // is not the same as unreadable is not the same as not-launched.
            return "runelite_version=read_error\n"
                    + "runelite_pluginhub_version=read_error\n"
                    + "runelite_launcher_version=read_error\n";
        }
    }

    private static String verOrElse(String v, String fallback)
    {
        return (v == null || v.isEmpty()) ? fallback : v;
    }

    private void checkStuckOffers()
    {
        if (!config.offerStuckEnabled()) return;
        long now       = System.currentTimeMillis();
        long threshold = config.offerStuckMinutes() * 60_000L;
        for (int i = 0; i < 8; i++)
        {
            SlotState s = slots[i];
            if (!"buying".equals(s.getStatus()) && !"selling".equals(s.getStatus())) continue;
            if (s.getQuantityDone() == 0) continue;
            if (s.getQuantityDone() >= s.getQuantityTotal()) continue;
            if (now - s.getLastChangedMs() > threshold)
            {
                discord.sendOfferStuck(s.getItemName(), i);
                if (config.pushoverEnabled())
                    pushover.send("Offer Stuck",
                            "Slot " + (i + 1) + " (" + s.getItemName() + ") may be stuck.", false);
                s.setLastChangedMs(now);
            }
        }
    }

    // -----------------------------------------------------------------------
    // Core resolver
    // -----------------------------------------------------------------------
    private void resolveAndWrite() throws Exception
    {
        String  ui      = buildUiState();
        String  slotStr = buildSlotState();
        String  invStr  = buildInventoryState();
        boolean geOpen  = isVisible(465, 7) || isVisible(465, 26) || isVisible(465, 4);

        if (!geOpen)
        {
            overlay.clearHighlight();
            panel.updateStatus("idle", "", false, false);
            writeRaw(ui + slotStr + invStr + idleFields());
            return;
        }

        Object suggestion = invoke(suggestionManager, "getSuggestion");
        Object error      = invoke(suggestionManager, "getSuggestionError");

        if (suggestion == null || error != null || isWait(suggestion))
        {
            overlay.clearHighlight();
            checkIdleAlert("");
            panel.updateStatus("idle", "", false, false);
            writeRaw(ui + slotStr + invStr + idleFields());
            return;
        }

        String  itemName    = getStringSafe(suggestion, "getName");
        int     itemId      = getIntSafe(suggestion, "getItemId");
        String  offerType   = getStringSafe(suggestion, "offerType");
        // 2.100: long, not int - this is the number the flipper TYPES into the
        // price box, and getIntSafe would truncate it above ~2.1b in silence.
        long    targetPrice = getLongSafe(suggestion, "getPrice");
        lastSuggestedPrice  = targetPrice;                 // 2.102: for /geoffer
        int     targetQty   = getIntSafe(suggestion, "getQuantity");
        boolean dumpAlert   = getBoolSafe(suggestion, "isDumpAlert");

        String suggestionKey = itemName + offerType + targetPrice + targetQty + dumpAlert;
        if (!suggestionKey.equals(lastSuggestionKey))
        {
            lastSuggestionKey      = suggestionKey;
            lastSuggestionChangeMs = System.currentTimeMillis();
        }

        String sugMeta = "item_name=" + itemName + "\n"
                + "item_id=" + itemId + "\n"
                + "offer_type=" + offerType + "\n"
                + "target_price=" + targetPrice + "\n"
                + "target_quantity=" + targetQty + "\n"
                + "is_dump_alert=" + dumpAlert + "\n";

        boolean slotOpen = getOpenSlot() != -1;
        if (!slotOpen)
            resolveHomeScreen(suggestion, ui, slotStr, invStr, sugMeta, itemName, dumpAlert);
        else
            resolveOfferScreen(suggestion, ui, slotStr, invStr, sugMeta, itemName, dumpAlert);
    }

    private void resolveHomeScreen(Object sug, String ui, String slotStr, String invStr,
                                   String sugMeta, String itemName,
                                   boolean dumpAlert) throws Exception
    {
        Object  accountStatus = invoke(accountStatusManager, "getAccountStatus");
        Widget  confirmWidget = getOfferChild(58);
        boolean setupOpen     = confirmWidget != null && !confirmWidget.isHidden();
        boolean collectNeeded = (boolean) invoke(accountStatus, "isCollectNeeded", sug, setupOpen);

        if (collectNeeded)
        {
            Widget topBar = client.getWidget(465, 6);
            if (topBar != null)
            {
                Widget btn = topBar.getChild(2);
                if (btn != null)
                {
                    emit("master_collect", "collect", btn,
                            new Rectangle(2, 1, 81, 18), null, null,
                            ui, slotStr, invStr, sugMeta, itemName, dumpAlert,
                            new String[]{"master_collect"});
                    discord.sendCollectNeeded();
                    if (config.pushoverEnabled())
                        pushover.send("Collect Needed",
                                "Items ready to collect from the GE.", false);
                    return;
                }
            }
        }
        else if (isAbort(sug))
        {
            int    boxId = (int) invoke(sug, "getBoxId");
            Widget slot  = client.getWidget(465, 7 + boxId);
            if (slot != null)
            {
                emit("abort_slot_" + (boxId + 1), "abort", slot, fullBounds(slot),
                        null, null,
                        ui, slotStr, invStr, sugMeta, itemName, dumpAlert,
                        new String[]{"abort_slot_" + (boxId + 1)});
                return;
            }
        }
        else if (isModify(sug))
        {
            int    boxId = (int) invoke(sug, "getBoxId");
            Widget slot  = client.getWidget(465, 7 + boxId);
            if (slot != null && !slot.isHidden())
            {
                emit("modify_slot_" + (boxId + 1), "modify", slot, fullBounds(slot),
                        null, null,
                        ui, slotStr, invStr, sugMeta, itemName, dumpAlert,
                        new String[]{"modify_slot_" + (boxId + 1)});
                return;
            }
        }
        else if (isBuy(sug))
        {
            int slotId = (int) invoke(accountStatus, "findEmptySlot");
            if (slotId != -1)
            {
                Widget slotWidget = client.getWidget(465, 7 + slotId);
                if (slotWidget != null)
                {
                    Widget buyBtn = slotWidget.getChild(0);
                    if (buyBtn != null && !buyBtn.isHidden())
                    {
                        emit("buy_slot_" + (slotId + 1), "normal", buyBtn,
                                new Rectangle(0, 0, 45, 44), null, null,
                                ui, slotStr, invStr, sugMeta, itemName, dumpAlert,
                                new String[]{"buy_slot_" + (slotId + 1)});
                        return;
                    }
                }
            }
        }
        else if (isSell(sug))
        {
            int    itemId = (int) invoke(sug, "getItemId");
            Widget inv    = client.getWidget(467, 0);
            if (inv == null) inv = client.getWidget(149, 0);
            if (inv != null)
            {
                Widget item = findInventoryItem(inv, itemId);
                if (item != null && !item.isHidden())
                {
                    emit("inventory_slot_" + (item.getIndex() + 1), "normal", item,
                            new Rectangle(0, 0, 34, 32), null, null,
                            ui, slotStr, invStr, sugMeta, itemName, dumpAlert,
                            new String[]{"inventory_slot_" + (item.getIndex() + 1)});
                    return;
                }
            }
        }

        overlay.clearHighlight();
        panel.updateStatus("idle", itemName, false, false);
        writeRaw(ui + slotStr + invStr
                + "action_required=false\naction=idle\ncopilot_status=idle\n"
                + "pending_actions=\n"
                + "x1=0\ny1=0\nx2=0\ny2=0\n"
                + "action2=\nx1_2=0\ny1_2=0\nx2_2=0\ny2_2=0\n"
                + sugMeta);
    }

    // 2.100 - THE GE OFFER PRICE IS NO LONGER A VARBIT, AND THE RAW NUMBER
    // KILLED THE WHOLE RESOLVE.
    //
    // 2026-10-01's game update deleted varbit 4398. `getVarbitValue(4398)`
    // does not return 0 for a varbit that is gone - it THROWS
    // IndexOutOfBoundsException, which aborted resolveOfferScreen() before it
    // wrote anything, so target_price, target_quantity and all four click
    // boxes published EMPTY while the Copilot panel plainly showed a price.
    // The flipper, in plugin mode, had no box to click and looped on whatever
    // it could find. Only `resolve_error` said why, and it is the sole reason
    // this took minutes rather than a day - the V2.19 wrapper earning its keep.
    //
    // The price is now VARP 1043, READ AS A LONG. Prices outgrew 32 bits -
    // the same widening that took RuneLite's GE API int -> long in 1.13.0 -
    // and a varbit cannot carry it, so Jagex dropped the varbit rather than
    // truncating it. runelite-api agrees: `VarbitID.GE_NEWOFFER_PRICE` exists
    // in 1.12.39 and 1.13.0 and is GONE from 1.13.1. Flipping Copilot's own
    // source reads `getVarpLongValue(1043)` for exactly this.
    //
    // **THIS IS WHY THE RULE SAYS SYMBOLS, NOT NUMBERS.** `4398` compiled
    // happily against an API that had already deleted the constant naming it.
    // Had this line said `VarbitID.GE_NEWOFFER_PRICE`, the 1.13.1 build would
    // have FAILED at compile time, launch.bat would have pinned back, and the
    // breakage would have arrived as a build error with a name on it instead
    // of as a flipper clicking inventory slot 3 in a loop. Every id here is a
    // symbol now.
    //
    // `getVarpLongValue` DOES NOT EXIST BEFORE 1.13.0, so this file no longer
    // compiles against the 1.12.39 fallback pin - launch.bat's PINNED must be
    // 1.13.0 or newer. That is not a loss: the live game has no varbit 4398
    // any more, so an older client could not read the price either.
    // 2.103 - THE OFFER PRICE IS LONG VARP 5753, AND THIS ONE IS MEASURED.
    //
    // Three versions guessed and two of them were wrong. 2.100 read varbit
    // 4398 (deleted by the update - threw, killed the resolve). 2.101 read
    // varp 1043 on the strength of Flipping Copilot's source, whose own TODO
    // said they had not confirmed it - it returns 0 and `set_price` never
    // cleared. 2.102 stopped guessing and MEASURED it: `/geoffer` scans every
    // varp for the price Copilot has suggested, because Josh types exactly
    // that number in. Selling at 2,006 with the offer screen open:
    //
    //     geoffer_scan_target=2006
    //     geoffer_scan_varps=              <- nothing in the 32-bit table
    //     geoffer_scan_varps_long=5753     <- one hit, in the 64-bit table
    //     geoffer_child_41=2,006 coins     <- and the screen agrees
    //
    // **IT IS A LONG VARP, WHICH IS WHY EVERY 32-BIT GUESS MISSED.** 5753 has
    // no name in runelite-api yet, but it sits immediately before
    // `GE_TAX_SLOT_LONG_0 = 5754` - a block of long GE varps that exists in
    // 1.13.1 and NOT in 1.13.0. The same update that deleted the varbit
    // created this. The price outgrew 32 bits and moved house; a varbit
    // cannot hold it and neither can an int varp.
    //
    // THE READ STILL CANNOT THROW AND STILL NAMES ITS SOURCE. That part of
    // 2.101 was right even though its varp was not: this sits on the first
    // line of resolveOfferScreen(), where any exception costs the whole offer
    // screen, and the field is what let a wrong number be spotted as wrong
    // rather than as a flipper looping. `ge_offer_price_source` reads
    // `varp_long_5753`, `varp_int_5753` (if it is ever narrowed),
    // `unreadable`, or `offline`, and `ge_offer_price` is published every
    // tick beside it. `/geoffer` stays - it found this in one reading and it
    // is how the next move gets found too.
    private static final int GE_SETUP_PRICE_VARP_LONG = 5753;   // 2.103, measured
    private volatile String offerPriceSource = "not_read";

    private long readOfferPrice()
    {
        try
        {
            long v = client.getVarpLongValue(GE_SETUP_PRICE_VARP_LONG);
            offerPriceSource = "varp_long_5753";
            return v;
        }
        catch (IllegalArgumentException stillAnIntVarp) { /* fall through */ }
        catch (Throwable t) { /* fall through */ }

        try
        {
            long v = client.getVarpValue(GE_SETUP_PRICE_VARP_LONG);
            offerPriceSource = "varp_int_5753";
            return v;
        }
        catch (Throwable t)
        {
            // -1 rather than 0: 0 is a REAL price (an untouched offer box) and
            // would read as "the price is already set to nothing", which is a
            // different instruction to every consumer than "I could not read
            // it". Same rule as mlm_eta_source withholding a guess.
            offerPriceSource = "unreadable";
            return -1L;
        }
    }

    private void resolveOfferScreen(Object sug, String ui, String slotStr, String invStr,
                                    String sugMeta, String itemName,
                                    boolean dumpAlert) throws Exception
    {
        String  offerType     = client.getVarbitValue(VarbitID.GE_NEWOFFER_TYPE) == 1 ? "sell" : "buy";
        int     currentItemId = client.getVarpValue(VarPlayerID.TRADINGPOST_SEARCH);
        long    offerPrice    = readOfferPrice();
        int     offerQuantity = client.getVarbitValue(VarbitID.GE_NEWOFFER_QUANTITY);
        // 2.100: CHATBOX_GE_SEARCH_RESULTS MOVED TODAY TOO - 10616884 (162.52)
        // in 1.12.39 and 1.13.0, 10616885 (162.53) in 1.13.1. Hardcoded, it
        // would have read the wrong child in silence and left `search_item`
        // permanently unresolvable, which is the quieter half of the same bug.
        Widget  searchResults = client.getWidget(ComponentID.CHATBOX_GE_SEARCH_RESULTS);
        boolean searchOpen    = searchResults != null && !searchResults.isHidden();

        // V2.19: were raw invoke() — a single renamed getter threw, killed
        // resolveAndWrite(), and froze the state file entirely. These are the
        // same getters resolveAndWrite() already reads via the safe wrappers.
        String  sugType   = getStringSafe(sug, "offerType");
        int     sugItemId = getIntSafe(sug, "getItemId");
        long    sugPrice  = getLongSafe(sug, "getPrice");   // 2.100: Suggestion.price is long
        int     sugQty    = getIntSafe(sug, "getQuantity");

        boolean typeMatches = offerType.equals(sugType);
        boolean itemMatches = currentItemId == sugItemId;

        List<String> pending = new ArrayList<>();

        if (typeMatches && itemMatches)
        {
            if (offerPrice != sugPrice)  pending.add("set_price");
            if (offerQuantity != sugQty) pending.add("set_qty");
            if (pending.isEmpty())       pending.add("confirm");
        }
        else if (typeMatches && currentItemId == -1 && searchOpen)
        {
            pending.add("search_item");
        }
        else
        {
            pending.add("back");
        }

        // Resolve widget for second action if two pending
        Widget secondWidget = null;
        Rectangle secondRel = null;
        if (pending.size() >= 2)
        {
            // If both set_price and set_qty are pending,
            // primary = set_price, secondary = set_qty
            Widget inv = client.getWidget(467, 0);
            if (inv == null) inv = client.getWidget(149, 0);
            boolean useAll = inv != null && inventoryCount(inv, sugItemId) == sugQty;
            secondWidget = useAll ? getOfferChild(50) : getOfferChild(51);
            secondRel    = new Rectangle(1, 6, 33, 23);
        }

        String[] pendingArr = pending.toArray(new String[0]);

        if (typeMatches && itemMatches && offerPrice == sugPrice && offerQuantity == sugQty)
        {
            Widget confirm = getOfferChild(58);
            if (confirm != null)
            {
                emit("confirm", "normal", confirm, new Rectangle(1, 1, 150, 38),
                        null, null,
                        ui, slotStr, invStr, sugMeta, itemName, dumpAlert, pendingArr);
                return;
            }
        }

        if (typeMatches && itemMatches)
        {
            if (offerPrice != sugPrice)
            {
                Widget priceBtn = getOfferChild(54);
                if (priceBtn != null)
                {
                    emit("set_price", "normal", priceBtn, new Rectangle(1, 6, 33, 23),
                            secondWidget, secondRel,
                            ui, slotStr, invStr, sugMeta, itemName, dumpAlert, pendingArr);
                    return;
                }
            }
            if (offerQuantity != sugQty)
            {
                Widget  inv    = client.getWidget(467, 0);
                if (inv == null) inv = client.getWidget(149, 0);
                boolean useAll = inv != null && inventoryCount(inv, sugItemId) == sugQty;
                Widget  qtyBtn = useAll ? getOfferChild(50) : getOfferChild(51);
                if (qtyBtn != null)
                {
                    String actionName = useAll ? "qty_all" : "set_qty";
                    emit(actionName, "normal", qtyBtn, new Rectangle(1, 6, 33, 23),
                            null, null,
                            ui, slotStr, invStr, sugMeta, itemName, dumpAlert, pendingArr);
                    return;
                }
            }
        }
        else if (typeMatches && currentItemId == -1 && searchOpen)
        {
            Widget results = searchResults;
            if (results != null)
            {
                String name = (String) invoke(sug, "getName");
                for (Widget w : results.getDynamicChildren())
                {
                    if (w.getName().equals("<col=ff9040>" + name + "</col>"))
                    {
                        emit("search_item", "normal", w, fullBounds(w),
                                null, null,
                                ui, slotStr, invStr, sugMeta, itemName, dumpAlert, pendingArr);
                        return;
                    }
                }
                Widget first = results.getChild(3);
                if (first != null && first.getItemId() == sugItemId)
                {
                    emit("search_item", "normal", first, fullBounds(first),
                            null, null,
                            ui, slotStr, invStr, sugMeta, itemName, dumpAlert, pendingArr);
                    return;
                }
            }
        }
        else
        {
            Widget back = client.getWidget(465, 4);
            if (back != null)
            {
                emit("back", "normal", back, fullBounds(back),
                        null, null,
                        ui, slotStr, invStr, sugMeta, itemName, dumpAlert, pendingArr);
                return;
            }
        }

        overlay.clearHighlight();
        panel.updateStatus("idle", itemName, false, false);
        writeRaw(ui + slotStr + invStr
                + "action_required=false\naction=idle\ncopilot_status=idle\n"
                + "pending_actions=\n"
                + "x1=0\ny1=0\nx2=0\ny2=0\n"
                + "action2=\nx1_2=0\ny1_2=0\nx2_2=0\ny2_2=0\n"
                + sugMeta);
    }

    // -----------------------------------------------------------------------
    // Idle alert
    // -----------------------------------------------------------------------
    private void checkIdleAlert(String itemName)
    {
        if (!config.idleAlertEnabled()) return;
        if (actionSinceMs == 0) return;
        long elapsed = System.currentTimeMillis() - actionSinceMs;
        if (elapsed > config.idleAlertSeconds() * 1000L)
        {
            discord.sendIdleAlert(itemName);
            if (config.pushoverEnabled())
                pushover.send("Action Pending",
                        "Still waiting for action" +
                                (itemName.isEmpty() ? "." : " on " + itemName + "."), false);
            actionSinceMs = 0;
        }
    }

    // -----------------------------------------------------------------------
    // Emit
    // -----------------------------------------------------------------------
    private void emit(String action, String actionType,
                      Widget w, Rectangle rel,
                      Widget w2, Rectangle rel2,
                      String ui, String slotStr, String invStr, String sugMeta,
                      String itemName, boolean dumpAlert, String[] pendingActions)
    {
        Rectangle b = w.getBounds();
        if (b == null)
        {
            overlay.clearHighlight();
            writeRaw(ui + slotStr + invStr
                    + "action_required=false\naction=idle\ncopilot_status=idle\n"
                    + "pending_actions=\n"
                    + "x1=0\ny1=0\nx2=0\ny2=0\n"
                    + "action2=\nx1_2=0\ny1_2=0\nx2_2=0\ny2_2=0\n"
                    + sugMeta);
            return;
        }

        overlay.setHighlight(
                new Rectangle(b.x + rel.x, b.y + rel.y, rel.width, rel.height),
                dumpAlert ? "dump" : actionType
        );

        java.awt.Canvas            canvas = client.getCanvas();
        java.awt.Point             loc;
        try { loc = canvas.getLocationOnScreen(); }
        catch (java.awt.IllegalComponentStateException e) { loc = new java.awt.Point(0, 0); }
        java.awt.GraphicsConfiguration gc = canvas.getGraphicsConfiguration();
        double sx = gc != null ? gc.getDefaultTransform().getScaleX() : 1.0;
        double sy = gc != null ? gc.getDefaultTransform().getScaleY() : 1.0;

        int x1 = (int)((loc.x + b.x + rel.x)             * sx);
        int y1 = (int)((loc.y + b.y + rel.y)             * sy);
        int x2 = (int)((loc.x + b.x + rel.x + rel.width) * sx);
        int y2 = (int)((loc.y + b.y + rel.y + rel.height)* sy);

        // Second action coordinates
        int    x1_2 = 0, y1_2 = 0, x2_2 = 0, y2_2 = 0;
        String action2 = "";
        if (w2 != null && rel2 != null && pendingActions.length >= 2)
        {
            Rectangle b2 = w2.getBounds();
            if (b2 != null)
            {
                x1_2   = (int)((loc.x + b2.x + rel2.x)              * sx);
                y1_2   = (int)((loc.y + b2.y + rel2.y)              * sy);
                x2_2   = (int)((loc.x + b2.x + rel2.x + rel2.width) * sx);
                y2_2   = (int)((loc.y + b2.y + rel2.y + rel2.height)* sy);
                action2 = pendingActions[1];
            }
        }

        if (!action.equals(lastAction) || dumpAlert != lastDumpAlert
                || !itemName.equals(lastItemName))
        {
            lastAction    = action;
            lastItemName  = itemName;
            lastDumpAlert = dumpAlert;
            actionSinceMs = System.currentTimeMillis();

            if (dumpAlert)
            {
                sound.playDumpAlert();
                if (config.discordNotifyDumpAlert())
                    discord.sendActionRequired(action, itemName, true);
                if (config.pushoverEnabled() && config.pushoverNotifyDumpAlert())
                    pushover.send("DUMP ALERT", itemName, true);
            }
            else
            {
                sound.playAction();
                discord.sendActionRequired(action, itemName, false);
                if (config.pushoverEnabled() && config.pushoverNotifyActionRequired())
                    pushover.send("Action Required",
                            action.replace("_", " ") +
                                    (itemName.isEmpty() ? "" : " — " + itemName), false);
            }
        }

        panel.updateStatus(action, itemName, true, dumpAlert);
        if (config.sessionSummaryEnabled())
            panel.updateSession(session.getTotalProfit(), session.getTotalFlips(),
                    session.getBestFlip(), session);

        if (config.fileOutputEnabled())
        {
            String pendingStr = String.join(",", pendingActions);
            writeRaw(ui + slotStr + invStr
                    + "action_required=true\n"
                    + "action=" + action + "\n"
                    + "pending_actions=" + pendingStr + "\n"
                    + "copilot_status=active\n"
                    + sugMeta
                    + "x1=" + x1 + "\n"
                    + "y1=" + y1 + "\n"
                    + "x2=" + x2 + "\n"
                    + "y2=" + y2 + "\n"
                    + "action2=" + action2 + "\n"
                    + "x1_2=" + x1_2 + "\n"
                    + "y1_2=" + y1_2 + "\n"
                    + "x2_2=" + x2_2 + "\n"
                    + "y2_2=" + y2_2 + "\n");
        }
    }

    // -----------------------------------------------------------------------
    // UI state builder
    // -----------------------------------------------------------------------
    private boolean isVisible(int id, int child)
    {
        Widget w = client.getWidget(id, child);
        return w != null && !w.isHidden();
    }

    // -----------------------------------------------------------------------
    // Login / connection helpers — feed the new login-state fields in
    // buildUiState() and baseIdleHeader(). All defensive: any client API
    // call that could throw during teardown/startup is wrapped.
    // -----------------------------------------------------------------------

    // Welcome / "Click here to play" overlay — shown after authentication
    // but before the player dismisses it to enter the world.
    //
    // EMPIRICAL FINDING (Gump12 test, 2026-05-27): during the entire
    // "Click here to play" window, GameState reports LOGGING_IN (NOT
    // LOGGED_IN as initially assumed). RuneLite holds LOGGING_IN from
    // successful auth through to the moment the player clicks Play.
    // This is API-driven and rock solid — no widget ID guessing needed.
    //
    // Widget 378 scan kept as a backup for the rare case where Welcome
    // content lingers into LOGGED_IN state on certain login flows.
    private boolean isWelcomeScreenVisible()
    {
        // Primary signal: API-driven, no widget IDs involved.
        if (lastGameState == GameState.LOGGING_IN) return true;

        // Backup: widget visibility scan. Only counts when we have a
        // local player (post-load), to avoid false-positiving on the
        // credentials screen which also lives in widget group 378.
        try
        {
            if (lastGameState == GameState.LOGGED_IN
                    && client.getLocalPlayer() != null)
            {
                for (int child = 0; child <= 50; child++)
                {
                    Widget w = client.getWidget(378, child);
                    if (w != null && !w.isHidden()) return true;
                }
            }
        }
        catch (Throwable t) { /* ignore */ }
        return false;
    }

    // Plugin v2.13 — Reported game_state. When the welcome ("Click here to
    // play") screen is up, isWelcomeScreenVisible() returns true even though
    // RuneLite still reports LOGGED_IN. In that case we override the emitted
    // game_state to WELCOME_SCREEN so a single field tells the AHK side it is
    // NOT yet in-world. welcome_screen_visible is still emitted separately and
    // unchanged. Once clicked through, this falls back to the real state name
    // (LOGGED_IN, etc.).
    private String gameStateString()
    {
        if (isWelcomeScreenVisible()) return "WELCOME_SCREEN";
        return lastGameState.name();
    }

    // Diagnostic: list visible widgets in a small set of candidate groups
    // (the ones that host login / welcome / world-select content). When
    // we're not LOGGED_IN, the AHK side can read this to learn exactly
    // which widget IDs fired for a given screen — useful for adding new
    // specific detectors over time without further empirical rounds.
    // Returns "" once we have a local player to avoid in-game overhead.
    private String getVisibleLoginWidgets()
    {
        if (lastGameState == GameState.LOGGED_IN
                && client.getLocalPlayer() != null) return "";
        StringBuilder sb = new StringBuilder();
        int[] groups = {378, 24, 25, 69, 162, 164, 165, 549, 596};
        try
        {
            for (int g : groups)
            {
                for (int c = 0; c <= 30; c++)
                {
                    Widget w = client.getWidget(g, c);
                    if (w != null && !w.isHidden())
                    {
                        if (sb.length() > 0) sb.append(",");
                        sb.append(g).append(".").append(c);
                        if (sb.length() > 300) return sb.toString();
                    }
                }
            }
        }
        catch (Throwable t) { /* ignore */ }
        return sb.toString();
    }

    // World Selector — shown when clicking "World Select" on the login
    // screen or logout panel. Widget group 69 in modern OSRS.
    private boolean isWorldSelectVisible()
    {
        try { if (isVisible(69, 0)) return true; }
        catch (Throwable t) { /* ignore */ }
        return false;
    }

    // Best-effort scrape of any text shown on the login screen widget
    // (group 378). Captures things like:
    //   "Your client needs to be updated. Please reload this page."
    //   "Connection lost. Please wait — attempting to re-establish."
    //   "Login server offline."
    //   "Error connecting to server."
    // Returns "" when LOGGED_IN so it doesn't leak into in-game writes.
    private String getLoginScreenMessage()
    {
        if (lastGameState == GameState.LOGGED_IN) return "";
        StringBuilder sb = new StringBuilder();
        try
        {
            // Widget group 378 hosts both the Welcome and Login screens.
            // Iterate children 0..30 collecting any visible text.
            for (int child = 0; child <= 30; child++)
            {
                Widget w = client.getWidget(378, child);
                if (w == null || w.isHidden()) continue;
                String t = w.getText();
                if (t == null || t.isEmpty()) continue;
                // Strip <col=...></col> markup and collapse whitespace
                t = t.replaceAll("<[^>]+>", "").replaceAll("\\s+", " ").trim();
                if (t.isEmpty()) continue;
                if (sb.length() > 0) sb.append(" | ");
                sb.append(t);
                if (sb.length() > 400) break;
            }
        }
        catch (Throwable t) { /* ignore */ }
        return sb.toString().replace('\n', ' ').replace('\r', ' ');
    }

    // Heuristic: did the server kick us back with "client needs update" or
    // a revision-mismatch message? Driven by login screen text + the last
    // system chat message (which sometimes contains the update notice
    // before the connection drops).
    private boolean isUpdateRequired()
    {
        // 2.118 - ASK THE CLIENT FIRST. This used to be only the text match
        // below, over getLoginScreenMessage() + lastSystemMessage. But
        // getLoginScreenMessage() is ALWAYS EMPTY: the login screen is
        // painted on the canvas and there is no API for its text (javap,
        // runelite-api 1.13.2). So on the login screen the haystack held
        // nothing but in-game chat, and this field published
        // update_required=false while the screen said "RuneScape has been
        // updated, please restart your client" - measured 2026-10-20, with
        // login_index=9 beside it. A field that cannot see the thing it is
        // named after still answers confidently, which is the worst kind.
        if (lastGameState != GameState.LOGGED_IN && safeLoginIndex() == 9) return true;
        String haystack = (getLoginScreenMessage() + " " + lastSystemMessage).toLowerCase();
        if (haystack.contains("update") && (haystack.contains("client") || haystack.contains("reload"))) return true;
        if (haystack.contains("revision") && haystack.contains("change")) return true;
        if (haystack.contains("game has been updated")) return true;
        return false;
    }

    // Safe wrappers — used in baseIdleHeader where the client may be in a
    // transitional state (CONNECTION_LOST, STARTING) and bare API calls
    // could in principle return junk or throw. Cheap defensive layer.
    private int safeLoginIndex() { try { return client.getLoginIndex(); } catch (Throwable t) { return -1; } }
    private int safeWorld()      { try { return client.getWorld(); }      catch (Throwable t) { return 0; } }
    private int safeRevision()   { try { return client.getRevision(); }   catch (Throwable t) { return 0; } }

    // Plugin v2.14 — Human-readable interpretation of getLoginIndex().
    // The OSRS login screen reuses a small set of state indices. The
    // notice/message pages (server-update notice, "client out of date",
    // etc.) are painted directly on the login canvas and are NOT widgets,
    // so their text cannot be read via the widget tree — getLoginIndex()
    // is the only reliable plugin-side discriminator. Confirmed mappings:
    //   2  = NORMAL        ordinary logged-out login state (RuneLite API
    //                       doc calls 2 the username/password form; this
    //                       Jagex-launcher client never shows that form)
    //   10 = NORMAL        ordinary logged-out state on this client
    //                       (revision 238) — covers BOTH the "Play Now /
    //                       <account>" login screen AND the welcome screen,
    //                       so it is screen-agnostic; use game_state /
    //                       welcome_screen_visible to tell those two apart.
    //                       Confirmed from Gump dumps 2026-06-16.
    //   4  = AUTHENTICATOR  6-digit authenticator form (RuneLite API doc;
    //                       not seen on this launcher setup)
    //   9  = CLIENT_UPDATE  "RuneScape has been updated / please restart
    //                       RuneLite" notice box — appears AFTER clicking OK
    //                       on a 24 server-update box when the client is now
    //                       out of date. Requires a RuneLite restart, NOT a
    //                       retry. Confirmed from Gump12 dump 2026-06-17.
    //   24 = SERVER_MESSAGE centre-screen notice box + OK
    //                       (e.g. "the game servers are currently being
    //                       updated") — confirmed from Gump12 dump 2026-06-16
    // Any other value is emitted as INDEX_<n> so a newly-encountered
    // screen can be identified the first time it appears, without another
    // code change. When you next hit the "RuneScape has been updated /
    // restart RuneLite" screen, read login_index off the .txt and tell me
    // the number so I can give it a named label here.
    private String loginStateLabel()
    {
        if (lastGameState == GameState.LOGGED_IN) return "IN_GAME";
        int idx = safeLoginIndex();
        switch (idx)
        {
            case -1: return "UNKNOWN";
            case 2:  return "NORMAL";
            case 10: return "NORMAL";
            case 4:  return "AUTHENTICATOR";
            case 9:  return "CLIENT_UPDATE";
            case 24: return "SERVER_MESSAGE";
            default: return "INDEX_" + idx;
        }
    }

    // True when the login screen is showing a notice/message box (a popup
    // that is NOT the normal logged-out / authenticator / world-select
    // flow). This is the "it is not just a plain login screen" flag the
    // AHK side can gate on. Confirmed notice indices: 24 = server-update
    // box (recoverable: click OK + retry), 9 = client-out-of-date box
    // (needs a RuneLite restart). They use DIFFERENT indices, so
    // login_state_label (SERVER_MESSAGE vs CLIENT_UPDATE) distinguishes the
    // recoverable case from the restart case on its own — no pixel check
    // needed for that distinction anymore.
    private boolean isLoginNoticeVisible()
    {
        if (lastGameState == GameState.LOGGED_IN) return false;
        int idx = safeLoginIndex();
        return idx == 9 || idx == 24;
    }

    // Age (seconds) of the last captured system chat message, or -1 if none.
    private long getLastSystemMessageAgeSeconds()
    {
        if (lastSystemMessageMs == 0) return -1;
        return (System.currentTimeMillis() - lastSystemMessageMs) / 1000L;
    }

    private long getPlayerIdleSeconds()
    {
        long mouseTicks = client.getMouseIdleTicks();
        long keyTicks   = client.getKeyboardIdleTicks();

        if (mouseTicks < lastMouseTicks || keyTicks < lastKeyTicks)
        {
            lastInputMs = System.currentTimeMillis();
        }

        lastMouseTicks = mouseTicks;
        lastKeyTicks   = keyTicks;

        return (System.currentTimeMillis() - lastInputMs) / 1000L;
    }

    private long getCopilotIdleSeconds()
    {
        if (lastSuggestionChangeMs == 0) return 0;
        return (System.currentTimeMillis() - lastSuggestionChangeMs) / 1000;
    }

    private long getGeSlotsTotalValue()
    {
        long v = 0;
        for (SlotState s : slots)
            if (!"empty".equals(s.getStatus()) && !"cancelled".equals(s.getStatus()))
                v += (long) s.getPriceEach() * s.getQuantityTotal();
        return v;
    }

    private int getServerRestartSeconds()
    {
        // 2.118 - THIS FIELD WAS DEAD, AND THE FLIPPER WAS WAITING ON IT.
        //
        // Flipping.ahk has had the whole behaviour since V9.04: Pushover on
        // detection, and "no new actions" once the countdown is under 120s.
        // It never fired once, because this returned -1 every time, for two
        // independent reasons:
        //
        //   1. It read widget 229,1. The countdown is at 163.0[0] -
        //      InterfaceID.PmChat.CONTAINER - confirmed on Josh's own Widget
        //      Inspector on 2026-10-20, text "System update in: 40:35".
        //   2. Even given the right widget the parse could not work. The
        //      regex [^0-9:] KEEPS the colon, so "System update in: 40:35"
        //      became the single token "40:35", and Integer.parseInt threw
        //      straight into an empty catch. A comment claiming the format
        //      was "X minutes, Y seconds" was the only evidence for it.
        //
        // Both halves silent, and -1 reads exactly like "no restart
        // scheduled", so nothing ever looked wrong. It shares the scan and
        // the parser with system_update_secs now - one reading, not two.
        net.runelite.api.widgets.Widget c =
                client.getWidget(net.runelite.api.gameval.InterfaceID.PmChat.CONTAINER);
        if (c == null) return -1;
        return parseSystemUpdateSeconds(findSystemUpdateLine(c)[0]);
    }

    private String buildUiState()
    {
        boolean loggedIn      = client.getGameState() == GameState.LOGGED_IN;
        boolean geMainPage    = isVisible(465, 7);
        // V2.18: was isVisible(465, 26) only. That widget child index moved and
        // the check silently went false while the offer screen was open, which
        // froze action= on the last suggestion and hung the AHK script. Varbit
        // 4439 = the GE slot currently being configured (0 = none) — the same
        // signal getOpenSlot() already uses, and stable across widget changes.
        // Widget check kept as a secondary so nothing regresses if it returns.
        int     geOpenSlotVb  = client.getVarbitValue(VarbitID.GE_SELECTEDSLOT);
        boolean geOfferScreen = geOpenSlotVb > 0 || isVisible(465, 26);
        boolean geHistoryOpen = isVisible(383, 0);
        boolean bankOpen      = isVisible(12, 0);
        boolean bankPinOpen   = isVisible(213, 0);

        boolean invStandalone = isVisible(149, 0) && !geMainPage && !bankOpen;
        boolean invGE         = isVisible(467, 0);
        boolean inventoryOpen = invStandalone || invGE;

        boolean equipOpen    = isVisible(387, 0);
        boolean prayerOpen   = isVisible(541, 0);
        boolean magicOpen    = isVisible(218, 0);
        boolean combatOpen   = isVisible(593, 0);
        boolean skillsOpen   = isVisible(320, 0);
        boolean questOpen    = isVisible(399, 0);
        boolean friendsOpen  = isVisible(429, 0);
        boolean clanOpen     = isVisible(707, 0);
        // 2.98 - logout_open WAS isVisible(182, 0), AND IT READ FALSE WITH THE
        // PANEL OPEN. Measured on a live client, 2026-09-28 18:01:54, with the
        // logout panel showing on screen:
        //
        //     logout_open=false
        //     wg_Logout_Panel_Logout_Button_Click_Area_state=ok
        //     ..._hidden=false   rect (3136,1710)-(3421,2026)
        //
        // 182.0 is InterfaceID.Logout.UNIVERSE, the interface ROOT. A root is
        // not the panel: it can be loaded and hidden while its children draw,
        // and here it is. It used to track the panel - the skiller logged
        // logout_open=true off it as late as 2026-09-20 - so this is a
        // game-side layout change, and it broke a READING rather than an id.
        // The widget was still found and still answered, it just answered a
        // different question. MISLABEL RATHER THAN FAIL LOUDLY, from a
        // container standing in for its contents.
        //
        // It cost a full logout loop on a live account: the skiller opened the
        // panel fifty times, asked this field, was told the panel was shut, and
        // clicked the opener again - never once reaching the Logout button that
        // was on screen the whole time.
        //
        // TEST THE THING THE CONSUMER IS ABOUT TO CLICK. Logout.LOGOUT is the
        // big Logout button itself, so this reading cannot disagree with the
        // click it authorises. As a SYMBOL, so a rename in a future
        // runelite-api fails the build instead of matching nothing for ever.
        boolean logoutOpen   = isVisible(InterfaceID.Logout.LOGOUT >>> 16,
                                         InterfaceID.Logout.LOGOUT & 0xFFFF);
        // Which component answered, so the next time this moves it is one
        // reading rather than an investigation. A bare false cannot say
        // whether it means shut, or asked the wrong thing again.
        String logoutOpenSource = "Logout.LOGOUT "
                + (InterfaceID.Logout.LOGOUT >>> 16) + "."
                + (InterfaceID.Logout.LOGOUT & 0xFFFF);
        boolean settingsOpen = isVisible(116, 0);

        String geOfferType = "none";
        // 2.101: published every tick, independent of whether Copilot is
        // suggesting anything, so the number can be checked against the price
        // on screen without waiting for a suggestion or a deploy.
        long   geOfferPrice = -1;
        int    geSlotOpen  = 0;
        if (geOfferScreen)
        {
            geOfferType = client.getVarbitValue(VarbitID.GE_NEWOFFER_TYPE) == 1 ? "sell" : "buy";
            // V2.18: varbit 4439 is already 1-8 (0 = none). Identical value to
            // the old getOpenSlot()+1, without the second varbit read.
            geSlotOpen  = geOpenSlotVb;
            geOfferPrice = readOfferPrice();
            if (geSlotOpen < 0) geSlotOpen = 0;
        }

        int    worldX = 0, worldY = 0, plane = 0;
        String playerName = "";
        if (client.getLocalPlayer() != null)
        {
            if (client.getLocalPlayer().getName() != null)
                playerName = client.getLocalPlayer().getName();
            WorldPoint wp = client.getLocalPlayer().getWorldLocation();
            worldX = wp.getX();
            worldY = wp.getY();
            plane  = wp.getPlane();
        }

        // Camera
        int cameraYaw   = client.getCameraYaw();   // 0-2047, 0=north, increases clockwise
        int cameraPitch = client.getCameraPitch();  // vertical angle
        int cameraZoom = client.getScale();

        // Convert yaw to compass degrees (0=north, 90=east etc)
        int compassDegrees = (int)((cameraYaw / 2048.0) * 360);

        long geValue    = getGeSlotsTotalValue();
        long totalWealth = inventoryValueGp + bankValueGp + equipmentValueGp + geValue;
        long playerIdle      = getPlayerIdleSeconds();
        long secsUntilLogout = Math.max(0, LOGOUT_THRESHOLD_SECONDS - playerIdle);
        long copilotIdle = getCopilotIdleSeconds();
        int  restartSecs = getServerRestartSeconds();

        return "timestamp=" + LocalDateTime.now().format(TS_FORMAT) + "\n"
                + "plugin_output_version=" + PLUGIN_OUTPUT_VERSION + "\n"
                + "account=" + playerName + "\n"
                + "logged_in=" + loggedIn + "\n"
                + "game_state=" + gameStateString() + "\n"
                + "login_index=" + safeLoginIndex() + "\n"
                + "login_state_label=" + loginStateLabel() + "\n"
                + "login_notice_visible=" + isLoginNoticeVisible() + "\n"
                + "current_world=" + safeWorld() + "\n"
                + "client_revision=" + safeRevision() + "\n"
                + buildClientVersionState()                  // 2.99
                + buildGameTickState()                        // 2.85
                + "welcome_screen_visible=" + isWelcomeScreenVisible() + "\n"
                + "world_select_open=" + isWorldSelectVisible() + "\n"
                + "connection_lost=" + (lastGameState == GameState.CONNECTION_LOST) + "\n"
                + "update_required=" + isUpdateRequired() + "\n"
                + "login_screen_message=" + getLoginScreenMessage() + "\n"
                + "visible_login_widgets=" + getVisibleLoginWidgets() + "\n"
                + "last_system_message=" + lastSystemMessage + "\n"
                + "last_system_message_age_seconds=" + getLastSystemMessageAgeSeconds() + "\n"
                + "world_x=" + worldX + "\n"
                + "world_y=" + worldY + "\n"
                + "plane=" + plane + "\n"
                + "camera_yaw=" + cameraYaw + "\n"
                + "camera_pitch=" + cameraPitch + "\n"
                + "camera_zoom=" + cameraZoom + "\n"
                + "compass_degrees=" + compassDegrees + "\n"
                + "player_idle_seconds=" + playerIdle + "\n"
                + "logout_in_seconds=" + secsUntilLogout + "\n"
                + "copilot_idle_seconds=" + copilotIdle + "\n"
                + "server_restart_seconds=" + restartSecs + "\n"
                + "ge_main_page=" + geMainPage + "\n"
                + "ge_offer_screen=" + geOfferScreen + "\n"
                + "ge_offer_type=" + geOfferType + "\n"
                + "ge_offer_price=" + geOfferPrice + "\n"              // 2.101
                + "ge_offer_price_source=" + offerPriceSource + "\n"   // 2.101
                + "ge_slot_open=" + geSlotOpen + "\n"
                + "ge_history_open=" + geHistoryOpen + "\n"
                + "bank_open=" + bankOpen + "\n"
                + "bank_pin_open=" + bankPinOpen + "\n"
                + "inventory_open=" + inventoryOpen + "\n"
                + "equipment_open=" + equipOpen + "\n"
                + "prayer_open=" + prayerOpen + "\n"
                + "magic_open=" + magicOpen + "\n"
                + "combat_options_open=" + combatOpen + "\n"
                + "skills_open=" + skillsOpen + "\n"
                + "quest_list_open=" + questOpen + "\n"
                + "friends_open=" + friendsOpen + "\n"
                + "clan_open=" + clanOpen + "\n"
                + "logout_open=" + logoutOpen + "\n"
                + "logout_open_source=" + logoutOpenSource + "\n"
                + "settings_open=" + settingsOpen + "\n"
                + "inventory_value_gp=" + inventoryValueGp + "\n"
                + "bank_value_gp=" + bankValueGp + "\n"
                // THE ZERO HAS TO SAY WHICH KIND IT IS. `container` = a bank
                // container has been read, so the number (0 included) is real.
                // `never_opened` = no bank seen this session, so 0 is UNKNOWN
                // and total_wealth_gp is understated by whatever is banked.
                + "bank_value_source=" + (bankSeen ? "container" : "never_opened") + "\n"
                + "equipment_value_gp=" + equipmentValueGp + "\n"
                + "ge_slots_value_gp=" + geValue + "\n"
                + "total_wealth_gp=" + totalWealth + "\n"
                + buildPortfolioState()
                + buildPortfolioItemsState()
                + buildClerkState()
                + buildCopilotPreferencesState()
                + buildApmAndMembershipState()
                + buildSceneState()
                + buildSpellbookState()                      // 2.108
                + buildSlayerState()                         // 2.108
                + buildSystemUpdateState()                   // 2.118
                + buildCombatState()                         // 2.119
                + buildTimersState()                         // 2.123
                + buildExtrasState()                         // 2.126
                + buildLoginGeometryState();                 // 2.118
    }

    private String buildSlotState()
    {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++)
        {
            SlotState s = slots[i];
            sb.append("slot_").append(i+1).append("_status=").append(s.getStatus()).append("\n");
            sb.append("slot_").append(i+1).append("_item=").append(s.getItemName()).append("\n");
            sb.append("slot_").append(i+1).append("_type=").append(s.getOfferType()).append("\n");
            sb.append("slot_").append(i+1).append("_done=").append(s.getQuantityDone()).append("\n");
            sb.append("slot_").append(i+1).append("_total=").append(s.getQuantityTotal()).append("\n");
            sb.append("slot_").append(i+1).append("_price=").append(s.getPriceEach()).append("\n");
            // 2.147: THE SLOT TOTAL, which is what every consumer reads this
            // as - the panel, the per-account header, the grand total and the
            // EOD Pushover. 2.145 published the per-item margin here and the
            // Pushover quietly added up margins. 0 = unknown / buying slot.
            long cp = getCopilotProfit(s, i);
            sb.append("slot_").append(i+1).append("_copilot_profit=").append(cp).append("\n");
            sb.append("slot_").append(i+1).append("_copilot_profit_fmt=")
                    .append(cp != 0 ? session.formatGp(cp) : "").append("\n");
            // 2.147: the margin per item, under its own name so it cannot be
            // mistaken for the slot's worth the way it was for two days.
            long cpe = getCopilotProfitEach(s);
            sb.append("slot_").append(i+1).append("_copilot_profit_each=").append(cpe).append("\n");
        }
        // 2.144: AFTER the loop, so it describes the slots just published.
        // Without it, "every slot reads 0" cannot be told from "nothing is for
        // sale" - and on 2026-12-06 it was the first of those for a whole day
        // while the End-of-Day Pushover quietly added the zeros up.
        sb.append("copilot_slot_profit_source=").append(copilotSlotProfitSource).append("\n");
        return sb.toString();
    }

    private String buildInventoryState()
    {
        StringBuilder sb = new StringBuilder();
        int itemCount = 0, freeSlots = 0;
        for (int i = 0; i < 28; i++)
        {
            InventorySlot s = inventorySlots[i];
            sb.append("inv_slot_").append(i+1).append("_id=").append(s.getItemId()).append("\n");
            sb.append("inv_slot_").append(i+1).append("_item=").append(s.getItemName()).append("\n");
            sb.append("inv_slot_").append(i+1).append("_qty=").append(s.getQuantity()).append("\n");
            sb.append("inv_slot_").append(i+1).append("_value=").append(s.getValueEach()).append("\n");
            if (s.getItemId() > 0) itemCount++;
            else freeSlots++;
        }
        sb.append("inv_total_items=").append(itemCount).append("\n");
        sb.append("inv_free_slots=").append(freeSlots).append("\n");
        sb.append(buildUntrackedInventoryState());  // v2.6 — alert for items not in FC portfolio
        return sb.toString();
    }

    // -----------------------------------------------------------------------
    // File output helpers
    // -----------------------------------------------------------------------
    private String idleFields()
    {
        String copilotStatus = suggestionManager == null ? "not_found" : "idle";
        return "action_required=false\n"
                + "action=idle\n"
                + "pending_actions=\n"
                + "copilot_status=" + copilotStatus + "\n"
                + "item_name=\nitem_id=\noffer_type=\ntarget_price=\ntarget_quantity=\nis_dump_alert=false\n"
                + "x1=0\ny1=0\nx2=0\ny2=0\n"
                + "action2=\nx1_2=0\ny1_2=0\nx2_2=0\ny2_2=0\n";
    }

    private String baseIdleHeader()
    {
        long geValue     = getGeSlotsTotalValue();
        long totalWealth = inventoryValueGp + bankValueGp + equipmentValueGp + geValue;
        return "timestamp=" + LocalDateTime.now().format(TS_FORMAT) + "\n"
                + "plugin_output_version=" + PLUGIN_OUTPUT_VERSION + "\n"
                + "account=\n"
                + "logged_in=false\n"
                + "game_state=" + gameStateString() + "\n"
                + "login_index=" + safeLoginIndex() + "\n"
                + "login_state_label=" + loginStateLabel() + "\n"
                + "login_notice_visible=" + isLoginNoticeVisible() + "\n"
                + "current_world=" + safeWorld() + "\n"
                + "client_revision=" + safeRevision() + "\n"
                + buildClientVersionState()                  // 2.99
                // 2.85: published here TOO. RuneLite only fires GameTick while
                // LOGGED_IN (2.3/2.4 established that empirically), so on this
                // path the numbers are the LAST tick of the previous session -
                // which is the honest answer, and game_tick_ms is what makes it
                // readable as one. A reader gating on freshness sees an age of
                // minutes; /tick names it outright as tick_state=offline.
                + buildGameTickState()
                + "welcome_screen_visible=" + isWelcomeScreenVisible() + "\n"
                + "world_select_open=" + isWorldSelectVisible() + "\n"
                + "connection_lost=" + (lastGameState == GameState.CONNECTION_LOST) + "\n"
                + "update_required=" + isUpdateRequired() + "\n"
                + "login_screen_message=" + getLoginScreenMessage() + "\n"
                + "visible_login_widgets=" + getVisibleLoginWidgets() + "\n"
                + "last_system_message=" + lastSystemMessage + "\n"
                + "last_system_message_age_seconds=" + getLastSystemMessageAgeSeconds() + "\n"
                + "world_x=0\nworld_y=0\nplane=0\n"
                + "camera_yaw=0\ncamera_pitch=0\ncamera_zoom=0\ncompass_degrees=0\n"
                + "player_idle_seconds=0\ncopilot_idle_seconds=0\n"
                + "server_restart_seconds=-1\n"
                + "ge_main_page=false\nge_offer_screen=false\nge_offer_type=none\nge_slot_open=0\n"
                + "ge_offer_price=-1\nge_offer_price_source=offline\n"   // 2.101
                + "ge_history_open=false\nbank_open=false\nbank_pin_open=false\n"
                + "inventory_open=false\nequipment_open=false\nprayer_open=false\n"
                + "magic_open=false\ncombat_options_open=false\nskills_open=false\n"
                + "quest_list_open=false\nfriends_open=false\nclan_open=false\n"
                + "logout_open=false\nlogout_open_source=offline\n"
                + "settings_open=false\n"
                + "inventory_value_gp=0\nbank_value_gp=0\nequipment_value_gp=0\n"
                // Present on BOTH headers so a reader never has to tell a
                // missing field from a missing value. Logged out the zeros are
                // deliberate, not an unread bank. (2.143)
                + "bank_value_source=offline\n"
                + "ge_slots_value_gp=0\ntotal_wealth_gp=0\n"
                + buildPortfolioState()
                // Logged out there is no portfolio to read, and "no_copilot"
                // would blame Copilot for the client sitting at the login
                // screen. Name the real reason. (2.104)
                // 2.144: the route is published on BOTH branches, or a reader
                // comparing two VMs sees the field vanish while logged out and
                // cannot tell that from an older plugin that never had it.
                + "copilot_profitcalc_route=" + copilotProfitRoute + "\n"
                + "portfolio_items_source=offline\n"
                + "portfolio_items_count=0\n"
                + "portfolio_items_dropped=0\n"
                + "portfolio_items_profit_sum=0\n"
                + "portfolio_items_check=offline\n"
                + "portfolio_items=\n"
                // 2.105: same reasoning — logged out, WHERE a holding sits is
                // unknown rather than "all of it in the bank", and a zero
                // ge_value would read as "nothing listed".
                + "portfolio_split_source=offline\n"
                + "portfolio_ge_value=-1\n"
                + "portfolio_hold_value=-1\n"
                + "portfolio_ge_qty=0\n"
                + "portfolio_split_check=offline\n"
                + "portfolio_item_split=\n"
                + buildClerkState()
                + buildCopilotPreferencesState()
                + buildApmAndMembershipState()
                + buildSceneState()
                + buildSpellbookState()                      // 2.108
                + buildSlayerState()                         // 2.108
                + buildSystemUpdateState()                   // 2.118
                + buildCombatState()                         // 2.119
                + buildTimersState()                         // 2.123
                + buildExtrasState()                         // 2.126
                + buildLoginGeometryState();                 // 2.118
    }

    private String buildClerkState()
    {
        java.awt.Canvas canvas = client.getCanvas();
        if (canvas == null)
            return "clerk_x1=0\nclerk_y1=0\nclerk_x2=0\nclerk_y2=0\n";

        java.awt.Point loc;
        try { loc = canvas.getLocationOnScreen(); }
        catch (java.awt.IllegalComponentStateException e)
        { return "clerk_x1=0\nclerk_y1=0\nclerk_x2=0\nclerk_y2=0\n"; }
        java.awt.GraphicsConfiguration gc = canvas.getGraphicsConfiguration();
        double sx = gc != null ? gc.getDefaultTransform().getScaleX() : 1.0;
        double sy = gc != null ? gc.getDefaultTransform().getScaleY() : 1.0;

        for (NPC npc : client.getTopLevelWorldView().npcs())
        {
            if (npc == null || npc.getId() != 2148) continue;

            Shape hull = npc.getConvexHull();
            if (hull == null) continue;

            Rectangle b = hull.getBounds();
            int x1 = (int) ((loc.x + b.x)              * sx);
            int y1 = (int) ((loc.y + b.y)              * sy);
            int x2 = (int) ((loc.x + b.x + b.width)   * sx);
            int y2 = (int) ((loc.y + b.y + b.height)  * sy);

            return "clerk_x1=" + x1 + "\n"
                    + "clerk_y1=" + y1 + "\n"
                    + "clerk_x2=" + x2 + "\n"
                    + "clerk_y2=" + y2 + "\n";
        }

        return "clerk_x1=0\nclerk_y1=0\nclerk_x2=0\nclerk_y2=0\n";
    }

    private String buildCopilotPreferencesState()
    {
        // 2.92: copilot_prefs_link says WHY these are blank, in the feed itself.
        // For a year these ten fields could be empty for two completely
        // different reasons — no manager, or a manager that threw — and both
        // looked identical to every reader. A blank with no cause attached sent
        // the AHK timeframe guard into "unverifiable" with nothing to act on.
        // Values: linked / field:<name> / typescan:<name> / field_null:<name> /
        // no_field_found / no_copilot / read_error.
        if (suggestionPreferencesManager == null)
        {
            String why = (copilotPlugin == null) ? "no_copilot" : copilotPrefsRoute;
            return "copilot_prefs_link=" + why + "\n"
                    + "copilot_sell_only=false\n"
                    + "copilot_risk_level=\n"
                    + "copilot_timeframe_minutes=\n"
                    + "copilot_reserved_slots=\n"
                    + "copilot_min_predicted_profit=\n"
                    + "copilot_dump_mode=false\n"
                    + "copilot_dump_min_profit=\n"
                    + "copilot_f2p_only=false\n"
                    + "copilot_blocked_items_count=\n"
                    + "copilot_profile=\n";
        }
        try
        {
            // sellOnlyMode is a volatile field — read directly
            boolean sellOnly      = (boolean) getFieldValue(suggestionPreferencesManager, "sellOnlyMode");

            // all other prefs are via public synchronized methods
            Object  riskLevel     = invoke(suggestionPreferencesManager, "getRiskLevel");
            int     timeframe     = (int)     invoke(suggestionPreferencesManager, "getTimeframe");
            Integer reservedSlots = (Integer) invoke(suggestionPreferencesManager, "getReservedSlots");
            // 2.141: LONG, NOT INTEGER, AND THIS IS THE THIRD TIME.
            //
            // Both of these are PRICES, and prices outgrew 32 bits — the same
            // widening that took the RuneLite API int -> long in 1.13.0 (2.97)
            // and killed the GE offer price in 2.100. Read live from the jar
            // the client actually loads, flipping-copilot of 2026-11-10 07:55
            // for RuneLite 1.13.6:
            //
            //   public synchronized java.lang.Long getMinPredictedProfit();
            //   public synchronized java.lang.Long getDumpMinPredictedProfit();
            //
            // Cast to Integer that throws ClassCastException, and because every
            // preference is read in ONE try block, one bad cast blanked all TEN
            // fields and reported copilot_prefs_link=read_error. Observed on
            // Credit at 19:55 on 2026-11-10 with 2.140 deployed and working as
            // designed otherwise: the one-hop holder resolve was correct, the
            // field names were correct, and the cast was not.
            //
            // WIDEN, DO NOT CAST. A cast back to Integer cannot be right in
            // either direction: it throws today, and if it ever did succeed it
            // would truncate a price in silence.
            Long    minProfit     = (Long)    invoke(suggestionPreferencesManager, "getMinPredictedProfit");
            boolean dumpMode      = (boolean) invoke(suggestionPreferencesManager, "isReceiveDumpSuggestions");
            Long    dumpMinProfit = (Long)    invoke(suggestionPreferencesManager, "getDumpMinPredictedProfit");
            boolean f2pOnly       = (boolean) invoke(suggestionPreferencesManager, "isF2pOnlyMode");
            Object  blockedItems  = invoke(suggestionPreferencesManager, "blockedItems");
            String  profile       = (String)  invoke(suggestionPreferencesManager, "getCurrentProfile");

            int blockedCount = blockedItems instanceof java.util.List
                    ? ((java.util.List<?>) blockedItems).size() : 0;

            // RiskLevel enum — use toApiValue() to get "low"/"medium"/"high"
            // matching what Copilot itself sends to its API
            String riskStr = "medium";
            if (riskLevel != null)
            {
                try { riskStr = (String) riskLevel.getClass().getMethod("toApiValue").invoke(riskLevel); }
                catch (Exception ex) { riskStr = riskLevel.getClass().getMethod("name").invoke(riskLevel).toString().toLowerCase(); }
            }

            return "copilot_prefs_link=" + copilotPrefsRoute + "\n"
                    + "copilot_sell_only=" + sellOnly + "\n"
                    + "copilot_risk_level=" + riskStr + "\n"
                    + "copilot_timeframe_minutes=" + timeframe + "\n"
                    + "copilot_reserved_slots=" + (reservedSlots != null ? reservedSlots : "auto") + "\n"
                    + "copilot_min_predicted_profit=" + (minProfit != null ? minProfit : "auto") + "\n"
                    + "copilot_dump_mode=" + dumpMode + "\n"
                    + "copilot_dump_min_profit=" + (dumpMinProfit != null ? dumpMinProfit : "auto") + "\n"
                    + "copilot_f2p_only=" + f2pOnly + "\n"
                    + "copilot_blocked_items_count=" + blockedCount + "\n"
                    + "copilot_profile=" + (profile != null ? profile : "") + "\n";
        }
        catch (Exception e)
        {
            // 2.141: THE BLANK HAS TO SAY WHY, AND "read_error" DID NOT.
            //
            // 2.92 wrote that rule for this very function and then left the
            // exception branch reporting a bare word. A log.warn is not a
            // diagnosis: the AHK side cannot read client.log and the AHK side is
            // the only thing that was ever going to notice. This one cost a jar
            // inspection to find a ClassCastException that the exception itself
            // names in full.
            //
            // The class name alone, not getMessage(): the message can run to a
            // paragraph and carry ':' and newlines, and this value sits in a
            // line-based key=value feed. "read_error:ClassCastException" is
            // enough to say which KIND of repair it needs.
            String cause = e.getClass().getSimpleName();
            log.warn("GEVisualAid: copilot prefs read error: {}: {}", cause, e.getMessage());
            return "copilot_prefs_link=read_error:" + cause + "\n"
                    + "copilot_sell_only=\n"
                    + "copilot_risk_level=\n"
                    + "copilot_timeframe_minutes=\n"
                    + "copilot_reserved_slots=\n"
                    + "copilot_min_predicted_profit=\n"
                    + "copilot_dump_mode=\n"
                    + "copilot_dump_min_profit=\n"
                    + "copilot_f2p_only=\n"
                    + "copilot_blocked_items_count=\n"
                    + "copilot_profile=\n";
        }
    }

    private String buildApmAndMembershipState()
    {
        // APM
        int[] apm        = getApmValues();
        int   apmLastMin = apm[0];
        int   apmSession = apm[1];

        // Membership — VarPlayer 1780, whole days only (Jagex server-side granularity)
        int    membershipDays   = client.getVarpValue(1780);
        String membershipExpiry;
        if (membershipDays > 0)
            membershipExpiry = LocalDate.now().plusDays(membershipDays).toString(); // YYYY-MM-DD
        else
            membershipExpiry = "none";

        return "apm_last_minute=" + apmLastMin + "\n"
                + "apm_session_avg=" + apmSession + "\n"
                + "membership_days_remaining=" + membershipDays + "\n"
                + "membership_expiry_date=" + membershipExpiry + "\n";
    }

    // -----------------------------------------------------------------------
    // Scene / tile / camera state (Plugin v2.21)
    //
    // Everything in here reads the scene, Perspective or the canvas, none of
    // which is safe off the client thread. updateSceneState() is therefore
    // called from onGameTick() only, and publishes a finished string that
    // buildSceneState() hands out to whichever thread is writing.
    // -----------------------------------------------------------------------
    private void updateSceneState()
    {
        // 2.108: ABOVE the Scene & Tiles gate below, deliberately. The
        // spellbook and slayer fields read no scene geometry - they are
        // varps, two cache tables and one interface - so gating them on a
        // scene toggle would make them vanish for a reason that has nothing
        // to do with them. Self-guarded, so a throw cannot reach the scene
        // build underneath it.
        try { updateSpellbookAndSlayer(client.getGameState() == GameState.LOGGED_IN); }
        catch (Throwable ignored) { }

        try
        {
            // V2.22: master gate. Off means off — no client reads at all,
            // not merely suppressed output.
            if (!config.sceneTrackingEnabled())
            {
                sceneStateBlock = SCENE_DISABLED_BLOCK;
                sceneStateMs    = System.currentTimeMillis();
                return;
            }

            boolean online = client.getGameState() == GameState.LOGGED_IN;
            // V2.33: apply any queued Shortest Path request here, on the
            // client thread, never in the HTTP handler.
            applyPendingConfig();
            if (online) applyPendingHop();
            // 2.73: the plugin ACTION no longer runs here - see the note on
            // pluginExec. Only the listing is built on the client thread.
            refreshPluginListSnapshot();
            if (online) updatePlayerActivity(); else resetPlayerActivity();
            int agReq = pendingAgStep;
            if (agReq != Integer.MIN_VALUE)
            {
                pendingAgStep = Integer.MIN_VALUE;
                agProgress = agReq < 0 ? 0 : agReq;
                log.info("GEVisualAid agility progress set to {}", agProgress);
            }
            if (online) applyPendingPath();
            // 2.109: the widget tree is client state, so the walk happens
            // here and the HTTP thread waits for it. Online only - there is
            // no interface tree at the login screen, and the handler answers
            // that case itself rather than waiting for a tick that will
            // never come.
            if (online) applyPendingWidgetTree();
            if (online) updateAggroTimer(); else aggroReset();
            if (online) updateMotherlode(); else mlmReset();
            sceneStateBlock = buildSceneBlock(online);
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid scene state error: {}", t.getMessage());
            try
            {
                sceneStateBlock = buildSceneBlock(false)
                        + "scene_error=" + t.getClass().getSimpleName() + "\n";
            }
            catch (Throwable ignored) { sceneStateBlock = "scene_error=fatal\n"; }
        }
        sceneStateMs = System.currentTimeMillis();
    }

    // Read by the file/HTTP writers on any thread. scene_age_ms is stamped at
    // emit time rather than at compute time, so a consumer can see instantly
    // whether the geometry below is live or a cached leftover.
    //
    // 2.139: the widget block is concatenated here rather than living inside
    // sceneStateBlock, because sceneStateBlock is REPLACED WHOLESALE by
    // SCENE_DISABLED_BLOCK when the scene gate is off — which is precisely how
    // the widget fields used to disappear with it.
    private String buildSceneState()
    {
        long age = sceneStateMs == 0 ? -1 : (System.currentTimeMillis() - sceneStateMs);
        return "scene_age_ms=" + age + "\n" + sceneStateBlock + widgetStateBlock;
    }

    // 2.139: the canvas origin and DPI transform. Factored out of
    // buildSceneBlock so the widget path can have it without the scene build:
    // it is three client calls and no scene read at all.
    private static final class CanvasXform
    {
        boolean ok = false;
        int     ox = 0, oy = 0;
        double  dsx = 1.0, dsy = 1.0;
    }
    private CanvasXform readCanvasXform()
    {
        CanvasXform c = new CanvasXform();
        try
        {
            java.awt.Canvas canvas = client.getCanvas();
            if (canvas != null)
            {
                java.awt.Point loc = canvas.getLocationOnScreen();
                c.ox = loc.x;
                c.oy = loc.y;
                java.awt.GraphicsConfiguration gc = canvas.getGraphicsConfiguration();
                c.dsx = gc != null ? gc.getDefaultTransform().getScaleX() : 1.0;
                c.dsy = gc != null ? gc.getDefaultTransform().getScaleY() : 1.0;
                c.ok  = true;
            }
        }
        catch (Throwable ignored) { c.ok = false; }
        return c;
    }

    // 2.139: the widget block, built every tick on the client thread and
    // independent of the scene gate. wg_enabled is emitted here now, so it
    // appears whether or not the scene build ran — a reader that could not see
    // wg_enabled could not tell "widgets are off" from "the scene is off".
    private void updateWidgetState()
    {
        boolean wantWidgets = false;
        try { wantWidgets = config.widgetsEnabled(); } catch (Throwable ignored) { }
        boolean online = client.getGameState() == GameState.LOGGED_IN;

        StringBuilder sb = new StringBuilder(256);
        sb.append("wg_enabled=").append(wantWidgets).append("\n");
        if (online && wantWidgets)
        {
            CanvasXform c = readCanvasXform();
            appendWidgets(sb, c.ok, c.ox, c.oy, c.dsx, c.dsy);
        }
        widgetStateBlock = sb.toString();
    }

    private String buildSceneBlock(boolean online)
    {
        StringBuilder sb = new StringBuilder(1024);
        sb.append("scene_enabled=true\n");
        sb.append("scene_online=").append(online).append("\n");

        boolean wantCamera    = cfgFlag("camera");
        boolean wantCanvas    = cfgFlag("canvas");
        boolean wantHover     = cfgFlag("hover");
        boolean wantWaypoints = cfgFlag("waypoints");
        boolean wantAggro     = cfgFlag("aggro");

        // Waypoints are expressed in desktop pixels, which cannot be produced
        // without the canvas origin — so asking for waypoints implies canvas.
        if (wantWaypoints) wantCanvas = true;

        sb.append("scene_camera_enabled=").append(wantCamera).append("\n");
        sb.append("scene_canvas_enabled=").append(wantCanvas).append("\n");
        sb.append("scene_hover_enabled=").append(wantHover).append("\n");
        sb.append("scene_waypoints_enabled=").append(wantWaypoints).append("\n");
        sb.append("scene_aggro_enabled=").append(wantAggro).append("\n");

        // ---- Camera / detached camera (features A and D) -------------------
        int  orbState = 0;
        int  camX = 0, camY = 0, camZ = 0;
        if (online && wantCamera)
        {
            try { orbState = client.getOculusOrbState(); } catch (Throwable ignored) { }
            try { camX = client.getCameraX(); camY = client.getCameraY(); camZ = client.getCameraZ(); }
            catch (Throwable ignored) { }
        }
        sb.append("detached_camera=").append(orbState == 1).append("\n");
        sb.append("oculus_orb_state=").append(orbState).append("\n");
        sb.append("camera_world_x=").append(camX).append("\n");
        sb.append("camera_world_y=").append(camY).append("\n");
        sb.append("camera_world_z=").append(camZ).append("\n");

        // ---- Canvas geometry ----------------------------------------------
        // Same maths buildClerkState() already uses in production: the canvas
        // origin on the desktop plus the display's DPI transform. Emitted in
        // full so a mismatch (stretched mode, a DPI change, a moved window)
        // is visible in the payload instead of silently skewing every pixel.
        java.awt.Canvas canvas   = null;
        boolean         canvasOk = false;
        int             ox = 0, oy = 0, cw = 0, ch = 0;
        int             dispW = 0, dispH = 0;
        double          dsx = 1.0, dsy = 1.0;
        try
        {
            canvas = wantCanvas ? client.getCanvas() : null;
            if (canvas != null)
            {
                cw = canvas.getWidth();
                ch = canvas.getHeight();
                java.awt.Point loc = canvas.getLocationOnScreen();
                ox = loc.x;
                oy = loc.y;
                java.awt.GraphicsConfiguration gc = canvas.getGraphicsConfiguration();
                dsx = gc != null ? gc.getDefaultTransform().getScaleX() : 1.0;
                dsy = gc != null ? gc.getDefaultTransform().getScaleY() : 1.0;
                if (gc != null)
                {
                    // V2.23: physical desktop resolution. getBounds() is in
                    // AWT's logical space, so it needs the same DPI factor
                    // applied as everything else here.
                    Rectangle db = gc.getBounds();
                    dispW = (int) (db.width  * dsx);
                    dispH = (int) (db.height * dsy);
                }
                canvasOk = true;
            }
        }
        catch (Throwable ignored) { canvasOk = false; }

        // 2.109a: PUBLISH THE TRANSFORM TO /widgettree, do not let it compute
        // its own. Shipped unfixed, /widgettree printed raw canvas bounds
        // under the same field name /widgets uses for desktop pixels - the
        // high alch button read rect=62,5,86,29 on one page and
        // rect=3370,1837,3406,1873 on the other. Two meanings, one word, and
        // the smaller one looks like a perfectly usable coordinate.
        // Captured rather than recomputed for the 2.104 reason: a second copy
        // of the same arithmetic is how two numbers drift apart in silence.
        wtCanvasOk = canvasOk;
        wtOx = ox; wtOy = oy; wtDsx = dsx; wtDsy = dsy; wtCw = cw; wtCh = ch;

        sb.append("canvas_ok=").append(canvasOk).append("\n");
        sb.append("canvas_screen_x=").append((int) (ox * dsx)).append("\n");
        sb.append("canvas_screen_y=").append((int) (oy * dsy)).append("\n");
        sb.append("canvas_w=").append(cw).append("\n");
        sb.append("canvas_h=").append(ch).append("\n");
        sb.append("canvas_screen_w=").append((int) (cw * dsx)).append("\n");
        sb.append("canvas_screen_h=").append((int) (ch * dsy)).append("\n");
        sb.append("canvas_dpi_scale_x=").append(dsx).append("\n");
        sb.append("canvas_dpi_scale_y=").append(dsy).append("\n");
        sb.append("display_w=").append(dispW).append("\n");
        sb.append("display_h=").append(dispH).append("\n");

        int vpX = 0, vpY = 0, vpW = 0, vpH = 0;
        if (online && wantCanvas)
        {
            try
            {
                vpX = client.getViewportXOffset();
                vpY = client.getViewportYOffset();
                vpW = client.getViewportWidth();
                vpH = client.getViewportHeight();
            }
            catch (Throwable ignored) { }
        }
        // V2.26: the rectangle every click box must stay inside. Zero-size
        // means the viewport is unavailable, in which case clipping is
        // skipped rather than rejecting everything.
        Rectangle vpRect = (vpW > 0 && vpH > 0) ? new Rectangle(vpX, vpY, vpW, vpH) : null;

        sb.append("viewport_x=").append(vpX).append("\n");
        sb.append("viewport_y=").append(vpY).append("\n");
        sb.append("viewport_w=").append(vpW).append("\n");
        sb.append("viewport_h=").append(vpH).append("\n");

        // ---- Scene identity -------------------------------------------------
        WorldView wv = null;
        int  baseX = -1, baseY = -1, scenePlane = -1;
        boolean instanced = false;
        String wvSource = "none";
        if (online && (wantHover || wantWaypoints || wantCanvas))
        {
            // V2.53: THE PLAYER'S world view, not the top level one. Sailing
            // puts the boat in its own WorldView, so aboard a boat the top
            // level view still described the mainland: base 2416,2120 while
            // the player stood at 15555,4423. Every scene scan - scenery,
            // npcs, ground items - swept the wrong arrays and reported zero
            // matches with a filter that was set correctly. The sailing
            // hooks appeared anyway only because those come from the Sailing
            // plugin's own boat model rather than from a scene scan, which
            // is what made the two disagree so visibly.
            try
            {
                Player lp = client.getLocalPlayer();
                if (lp != null)
                {
                    wv = lp.getWorldView();
                    if (wv != null) wvSource = "player";
                }
            }
            catch (Throwable ignored) { wv = null; }
            if (wv == null)
            {
                try
                {
                    wv = client.getTopLevelWorldView();
                    if (wv != null) wvSource = "toplevel";
                }
                catch (Throwable ignored) { wv = null; }
            }
            try
            {
                if (wv != null)
                {
                    baseX      = wv.getBaseX();
                    baseY      = wv.getBaseY();
                    scenePlane = wv.getPlane();
                    instanced  = wv.isInstance();
                }
            }
            catch (Throwable ignored) { }
        }
        sb.append("scene_base_x=").append(baseX).append("\n");
        sb.append("scene_base_y=").append(baseY).append("\n");
        sb.append("scene_plane=").append(scenePlane).append("\n");
        sb.append("scene_instanced=").append(instanced).append("\n");
        // Which view the scans are actually using. A base nowhere near the
        // player is the symptom; this names the cause without guesswork.
        sb.append("scene_wv_source=").append(wvSource).append("\n");

        // ---- Hovered tile (feature B) ---------------------------------------
        // The heaviest item in this block by a wide margin — it sweeps the
        // scene plane every tick. Off by default for that reason.
        int[] hover = null;
        int   mouseX = -1, mouseY = -1;
        if (online && wantHover && wv != null)
        {
            try
            {
                net.runelite.api.Point m = client.getMouseCanvasPosition();
                if (m != null) { mouseX = m.getX(); mouseY = m.getY(); }
                hover = findHoverTile(wv, mouseX, mouseY);
            }
            catch (Throwable ignored) { hover = null; }
        }
        sb.append("mouse_canvas_x=").append(mouseX).append("\n");
        sb.append("mouse_canvas_y=").append(mouseY).append("\n");
        sb.append("hover_valid=").append(hover != null).append("\n");
        sb.append("hover_x=").append(hover != null ? hover[0] : -1).append("\n");
        sb.append("hover_y=").append(hover != null ? hover[1] : -1).append("\n");
        sb.append("hover_plane=").append(hover != null ? hover[2] : -1).append("\n");
        sb.append("hover_canvas_x=").append(hover != null ? hover[3] : -1).append("\n");
        sb.append("hover_canvas_y=").append(hover != null ? hover[4] : -1).append("\n");

        // V2.23: the same values in real desktop pixels, so a consumer can
        // click them directly instead of repeating the DPI maths. Requires
        // the canvas origin, so -1 when canvas geometry is unavailable or
        // switched off rather than a misleading raw canvas value.
        sb.append("mouse_screen_x=").append(canvasOk && mouseX >= 0 ? toScreenX(mouseX, ox, dsx) : -1).append("\n");
        sb.append("mouse_screen_y=").append(canvasOk && mouseY >= 0 ? toScreenY(mouseY, oy, dsy) : -1).append("\n");
        sb.append("hover_screen_x=").append(canvasOk && hover != null ? toScreenX(hover[3], ox, dsx) : -1).append("\n");
        sb.append("hover_screen_y=").append(canvasOk && hover != null ? toScreenY(hover[4], oy, dsy) : -1).append("\n");

        // ---- Entity sets (v2.65) -------------------------------------------
        // Before the three entity appenders below, which read the merged
        // strings this produces.
        try { rebuildEntitySets(); } catch (Throwable ignored) { }
        sb.append("entity_sets_available=").append(esAvailable).append("\n");
        sb.append("entity_sets_active=").append(esActive).append("\n");
        sb.append("entity_set_conflicts=").append(esConflicts).append("\n");

        // v2.67: filter text present, family switched off. Each half reads
        // honestly on its own and the pair still looks like "matched
        // nothing", so the combination is called out explicitly.
        StringBuilder offCfg = new StringBuilder();
        try { if (!config.gameObjectsEnabled()   && !esScenery.trim().isEmpty())
                  esOff(offCfg, "scenery"); }  catch (Throwable ignored) { }
        try { if (!config.npcTrackingEnabled()   && !esNpcs.trim().isEmpty())
                  esOff(offCfg, "npcs"); }     catch (Throwable ignored) { }
        try { if (!config.groundItemsEnabled()   && !esItems.trim().isEmpty())
                  esOff(offCfg, "items"); }    catch (Throwable ignored) { }
        try { if (!config.itemBoxesEnabled()     && !esBoxes.trim().isEmpty())
                  esOff(offCfg, "carried"); }  catch (Throwable ignored) { }
        sb.append("filters_configured_but_off=").append(offCfg).append("\n");

        // ---- Named waypoints, world tile -> absolute desktop pixels (C) -----
        if (wantWaypoints)
        {
            try { rebuildWaypoints(); } catch (Throwable ignored) { }
        }
        else if (!wpNames.isEmpty())
        {
            wpNames.clear();
            wpCoords.clear();
            wpBundle.clear();
            wpConflicts.clear();
            wpActiveBundles = "";
            waypointSpecRaw = null;
        }

        // V2.24: player position and camera yaw, read once for the bearing
        // fields below rather than per waypoint.
        WorldPoint playerLoc = null;
        int        playerYaw = 0;
        // 2.94: ALWAYS resolved while online, and PUBLISHED. It was read here
        // for years and never emitted — every distance in this feed is measured
        // FROM the player, so the one tile the whole file is relative to was the
        // one tile a consumer could not have. Anything wanting "is that spot
        // near me" had to borrow a waypoint's dist_tiles and inherit a waypoint.
        //
        // No toggle, for the same reason the game tick has none (2.85): this is
        // two ints a tick, and a switch whose only power is to make a free field
        // absent is a way to break a consumer silently. The old `needPlayer`
        // gate stays only in spirit — the read is cheap and now unconditional.
        if (online)
        {
            try
            {
                if (client.getLocalPlayer() != null)
                    playerLoc = client.getLocalPlayer().getWorldLocation();
                playerYaw = client.getCameraYaw();
            }
            catch (Throwable ignored) { }
        }
        // Name which kind of nothing it is: offline and "logged in but the
        // client would not say" are different repairs and identical as -1.
        sb.append("player_world_x=").append(playerLoc != null ? playerLoc.getX() : -1).append("\n");
        sb.append("player_world_y=").append(playerLoc != null ? playerLoc.getY() : -1).append("\n");
        sb.append("player_world_plane=").append(playerLoc != null ? playerLoc.getPlane() : -1).append("\n");
        sb.append("player_pos_state=").append(
                playerLoc != null ? "ok" : (online ? "unavailable" : "offline")).append("\n");

        StringBuilder names = new StringBuilder();
        for (int i = 0; i < wpNames.size(); i++)
        {
            if (names.length() > 0) names.append(",");
            names.append(wpNames.get(i));
        }
        StringBuilder conflicts = new StringBuilder();
        for (int i = 0; i < wpConflicts.size(); i++)
        {
            if (conflicts.length() > 0) conflicts.append(",");
            conflicts.append(wpConflicts.get(i));
        }
        sb.append("waypoint_count=").append(wpNames.size()).append("\n");
        sb.append("waypoint_names=").append(names).append("\n");
        sb.append("waypoint_bundles_active=").append(wpActiveBundles).append("\n");
        sb.append("waypoint_name_conflicts=").append(conflicts).append("\n");

        for (int i = 0; i < wpNames.size(); i++)
        {
            String name    = wpNames.get(i);
            int[]  c       = wpCoords.get(i);
            int    wx      = c[0];
            int    wy      = c[1];
            int    wx2     = c[2];
            int    wy2     = c[3];
            int    wp      = c[4] < 0 ? (scenePlane < 0 ? 0 : scenePlane) : c[4];
            boolean isClus = c[5] == 1;

            String state = "offline";
            int[]  box   = null;
            int[]  counts = new int[]{ isClus ? (wx2 - wx + 1) * (wy2 - wy + 1) : 1, 0 };
            if (online && wv != null)
            {
                if (instanced) state = "instanced";
                else if (isClus)
                {
                    Object[] r = resolveCluster(wv, wx, wy, wx2, wy2, wp,
                            canvasOk, ox, oy, dsx, dsy, counts, vpRect);
                    state = (String) r[0];
                    box   = (int[])  r[1];
                }
                else
                {
                    Object[] r = resolveTile(wv, wx, wy, wp, canvasOk, ox, oy, dsx, dsy, vpRect);
                    state = (String) r[0];
                    box   = (int[])  r[1];
                    counts[1] = box != null ? 1 : 0;
                }
            }

            // V2.24: bearing is computed for every waypoint whatever its
            // state — an offscreen tile still has a known world position, and
            // this is what tells the consumer which way to turn the camera.
            // For a cluster it is measured to the centre of the area.
            int bearX = isClus ? (wx + wx2) / 2 : wx;
            int bearY = isClus ? (wy + wy2) / 2 : wy;
            Object[] bear = online
                    ? bearingTo(playerLoc, bearX, bearY, playerYaw)
                    : new Object[]{ -1, -1, -999, "UNKNOWN" };

            String k = "wp_" + name + "_";
            sb.append(k).append("type=").append(isClus ? "cluster" : "tile").append("\n");
            sb.append(k).append("bundle=").append(wpBundle.get(i)).append("\n");
            sb.append(k).append("world_x=").append(wx).append("\n");
            sb.append(k).append("world_y=").append(wy).append("\n");
            if (isClus)
            {
                sb.append(k).append("world_x2=").append(wx2).append("\n");
                sb.append(k).append("world_y2=").append(wy2).append("\n");
                sb.append(k).append("tiles_total=").append(counts[0]).append("\n");
                sb.append(k).append("tiles_visible=").append(counts[1]).append("\n");
            }
            sb.append(k).append("plane=").append(wp).append("\n");
            sb.append(k).append("state=").append(state).append("\n");
            sb.append(k).append("visible=").append(box != null).append("\n");
            sb.append(k).append("screen_x=").append(box != null ? box[0] : -1).append("\n");
            sb.append(k).append("screen_y=").append(box != null ? box[1] : -1).append("\n");
            sb.append(k).append("x1=").append(box != null ? box[2] : -1).append("\n");
            sb.append(k).append("y1=").append(box != null ? box[3] : -1).append("\n");
            sb.append(k).append("x2=").append(box != null ? box[4] : -1).append("\n");
            sb.append(k).append("y2=").append(box != null ? box[5] : -1).append("\n");
            sb.append(k).append("click_x1=").append(box != null ? box[6] : -1).append("\n");
            sb.append(k).append("click_y1=").append(box != null ? box[7] : -1).append("\n");
            sb.append(k).append("click_x2=").append(box != null ? box[8] : -1).append("\n");
            sb.append(k).append("click_y2=").append(box != null ? box[9] : -1).append("\n");
            sb.append(k).append("dist_tiles=").append(bear[0]).append("\n");
            sb.append(k).append("bearing_deg=").append(bear[1]).append("\n");
            sb.append(k).append("rel_bearing_deg=").append(bear[2]).append("\n");
            sb.append(k).append("direction=").append(bear[3]).append("\n");
        }

        // ---- Ground items and NPCs (V2.27) ----------------------------------
        boolean wantItems = false, wantNpcs = false;
        try { wantItems = config.groundItemsEnabled(); } catch (Throwable ignored) { }
        try { wantNpcs  = config.npcTrackingEnabled(); } catch (Throwable ignored) { }
        sb.append("gi_enabled=").append(wantItems).append("\n");
        sb.append("npc_enabled=").append(wantNpcs).append("\n");

        if (online && wantItems && wv != null && !instanced)
            appendGroundItems(sb, wv, playerLoc, playerYaw, scenePlane,
                    canvasOk, ox, oy, dsx, dsy, vpRect);
        else
            sb.append("gi_count=0\n");

        if (online && wantNpcs && wv != null)
            appendNpcs(sb, wv, playerLoc, playerYaw, canvasOk, ox, oy, dsx, dsy, vpRect);
        else
            sb.append("npc_count=0\n");

        // ---- Carried items (v2.66) ------------------------------------------
        boolean wantBoxes = false;
        try { wantBoxes = config.itemBoxesEnabled(); } catch (Throwable ignored) { }
        sb.append("ib_enabled=").append(wantBoxes).append("\n");
        if (online && wantBoxes)
            appendItemBoxes(sb, canvasOk, ox, oy, dsx, dsy);
        else
            sb.append("ib_count=0\n");

        boolean wantObjs = false;
        try { wantObjs = config.gameObjectsEnabled(); } catch (Throwable ignored) { }
        sb.append("go_enabled=").append(wantObjs).append("\n");
        if (online && wantObjs && wv != null)
            appendGameObjects(sb, wv, playerLoc, playerYaw, scenePlane,
                    canvasOk, ox, oy, dsx, dsy, vpRect);
        else
            sb.append("go_count=0\n");

        // ---- Loading lines and movement flags (V2.32) -----------------------
        boolean wantLoad = false, wantMove = false;
        try { wantLoad = config.loadingLinesEnabled(); } catch (Throwable ignored) { }
        try { wantMove = config.movementFlagsEnabled(); } catch (Throwable ignored) { }
        sb.append("load_enabled=").append(wantLoad).append("\n");
        sb.append("move_enabled=").append(wantMove).append("\n");

        if (online && wantLoad && wv != null && playerLoc != null)
            appendLoadingLines(sb, wv, playerLoc, scenePlane, canvasOk, ox, oy, dsx, dsy, vpRect);

        if (online && wantMove && wv != null && playerLoc != null)
            appendMovementFlags(sb, wv, playerLoc, hover, scenePlane,
                    canvasOk, ox, oy, dsx, dsy, vpRect);

        // ---- Vitals and widgets (V2.43) -------------------------------------
        boolean wantVitals = false;
        try { wantVitals  = config.vitalsEnabled();  } catch (Throwable ignored) { }
        sb.append("vit_enabled=").append(wantVitals).append("\n");
        if (online && wantVitals)  appendVitals(sb);
        // 2.139: the widgets are NOT appended here any more. They moved to
        // updateWidgetState(), called from onGameTick outside this gate, because
        // nothing in appendWidgets reads the scene and being in here made the
        // whole widget feed vanish whenever Scene & Tiles was off. Emitting
        // them in both places would duplicate every wg_ line on /state.

        // ---- Sailing (V2.49) ------------------------------------------------
        boolean wantSail = false;
        try { wantSail = config.sailingEnabled(); } catch (Throwable ignored) { }
        sb.append("sail_enabled=").append(wantSail).append("\n");
        if (online && wantSail)
            appendSailing(sb, wv, playerLoc, playerYaw, canvasOk, ox, oy, dsx, dsy, vpRect);

        // ---- Bank, attack style, prayers (V2.48) ----------------------------
        boolean wantBank = false, wantAtt = false, wantPray = false;
        try { wantBank = config.bankTrackingEnabled();   } catch (Throwable ignored) { }
        try { wantAtt  = config.attackStyleEnabled();    } catch (Throwable ignored) { }
        try { wantPray = config.prayerTrackingEnabled(); } catch (Throwable ignored) { }
        sb.append("bank_enabled=").append(wantBank).append("\n");
        sb.append("att_enabled=").append(wantAtt).append("\n");
        sb.append("pray_enabled=").append(wantPray).append("\n");
        if (online && wantBank) appendBank(sb);
        if (online && wantAtt)  appendAttackStyle(sb);
        if (online && wantPray) appendPrayers(sb);

        // ---- Runes and remaining casts (V2.47) ------------------------------
        boolean wantRunes = false;
        try { wantRunes = config.runeTrackingEnabled(); } catch (Throwable ignored) { }
        sb.append("rune_enabled=").append(wantRunes).append("\n");
        if (online && wantRunes) appendRunes(sb);

        // ---- Easy Blast Furnace (V2.45) -------------------------------------
        boolean wantBf = false;
        try { wantBf = config.blastFurnaceEnabled(); } catch (Throwable ignored) { }
        sb.append("bf_enabled=").append(wantBf).append("\n");
        if (online && wantBf)
        {
            appendBlastFurnaceState(sb);
            appendBlastFurnace(sb, wv, playerLoc, playerYaw, canvasOk, ox, oy, dsx, dsy, vpRect);
        }
        else
        {
            sb.append("bf_step_count=0\n");
        }

        // ---- Motherlode Mine (2.86) -----------------------------------------
        boolean wantMlm = false;
        try { wantMlm = config.motherlodeEnabled(); } catch (Throwable ignored) { }
        sb.append("mlm_enabled=").append(wantMlm).append("\n");
        if (online && wantMlm) appendMotherlode(sb, playerLoc);
        else
        {
            // No mlm_flow_state here, deliberately. "unknown" beside
            // mlm_enabled=false would read as "switched on and unable to see
            // the struts", which is a different repair. Its absence beside
            // mlm_enabled=false has exactly one meaning.
            sb.append("mlm_strut_count=0\nmlm_dep_count=0\n");
        }

        // ---- Agility (V2.40) ------------------------------------------------
        boolean wantAgility = false;
        try { wantAgility = config.agilityTrackingEnabled(); } catch (Throwable ignored) { }
        sb.append("agility_enabled=").append(wantAgility).append("\n");
        if (online && wantAgility && wv != null)
            appendAgility(sb, wv, playerLoc, playerYaw, scenePlane,
                    canvasOk, ox, oy, dsx, dsy, vpRect);
        else
            sb.append("agility_obstacle_count=0\nagility_mark_count=0\n");

        // ---- Player activity (V2.38) ----------------------------------------
        boolean wantAct = false;
        try { wantAct = config.playerActivityEnabled(); } catch (Throwable ignored) { }
        sb.append("player_act_enabled=").append(wantAct).append("\n");
        if (online && wantAct) appendPlayerActivity(sb);

        // ---- Runite rocks and world hop (V2.37) -----------------------------
        boolean wantRunite = false;
        try { wantRunite = config.runiteTrackingEnabled(); } catch (Throwable ignored) { }
        sb.append("runite_enabled=").append(wantRunite).append("\n");
        sb.append("hop_status=").append(hopStatus).append("\n");
        sb.append("hop_requested_world=").append(hopLastRequested).append("\n");
        sb.append("current_world=").append(safeInt(() -> client.getWorld())).append("\n");
        if (online && wantRunite) appendRuniteRocks(sb);
        else                      sb.append("runite_count=0\n");

        // ---- Shortest Path route (V2.33) ------------------------------------
        boolean wantPath = false;
        try { wantPath = config.pathTrackingEnabled(); } catch (Throwable ignored) { }
        sb.append("path_enabled=").append(wantPath).append("\n");
        // 2.117: WHICH Shortest Path API answered. Its signature changed
        // under us and path_state said "no_plugin", blaming a plugin that
        // was enabled and active. none / int_set / string_int_targets - so
        // the next change names itself instead of looking like absence.
        sb.append("path_api=").append(spApi).append("\n");
        if (online && wantPath)
            appendPath(sb, wv, playerLoc, scenePlane, canvasOk, ox, oy, dsx, dsy, vpRect);
        else
            sb.append("path_state=disabled\npath_length=0\n");

        // ---- NPC aggression timer -------------------------------------------
        // V2.22: RuneLite's own NPC Aggression Timer is preferred over our
        // estimate whenever it is running. Its infobox carries the exact
        // end instant, calibrated by their logic, so there is nothing to
        // re-derive. The v2.21 estimate stays as the fallback for when that
        // plugin is disabled.
        boolean wildy = false;
        if (online && wantAggro)
        {
            // VarBit 5963 — IN_WILDERNESS. Raw id to match the existing style
            // in this file (4439 / 4397 are used the same way).
            try { wildy = client.getVarbitValue(5963) > 0; } catch (Throwable ignored) { }
        }

        String  aggroState  = "UNKNOWN";
        String  aggroSource = "disabled";
        long    aggroLeft   = -1;
        boolean useRl       = true;
        try { useRl = config.aggroUseRuneLitePlugin(); } catch (Throwable ignored) { }

        if (online && wantAggro)
        {
            aggroSource = "none";

            if (useRl)
            {
                long[] rl = readRuneLiteAggroTimer();
                if (rl[1] == 1)                 // live AggressionTimer infobox
                {
                    aggroLeft   = rl[0];
                    aggroSource = "runelite";
                    aggroSawRlTimer = true;
                }
                else if (rl[2] == 1)            // UncalibratedInfobox showing
                {
                    aggroSource = "uncalibrated";
                }
                else if (aggroSawRlTimer)       // was running, now culled
                {
                    aggroLeft   = 0;
                    aggroSource = "runelite_expired";
                }
            }

            // Fall back to the internal estimate only when RuneLite gave us
            // nothing at all — never override a real reading with a guess.
            if (aggroLeft < 0 && !"uncalibrated".equals(aggroSource) && aggroKnown)
            {
                long elapsed = System.currentTimeMillis() - aggroStartMs;
                aggroLeft    = Math.max(0, (AGGRO_DURATION_MS - elapsed) / 1000L);
                aggroSource  = "internal";
            }

            if (wildy)             aggroState = "ALWAYS_AGGRESSIVE";
            else if (aggroLeft < 0) aggroState = "UNKNOWN";
            else                    aggroState = aggroLeft > 0 ? "AGGRESSIVE" : "UNAGGRESSIVE";
        }

        boolean internalSrc = "internal".equals(aggroSource);
        sb.append("aggro_state=").append(aggroState).append("\n");
        sb.append("aggro_seconds_remaining=").append(aggroLeft).append("\n");
        sb.append("aggro_source=").append(aggroSource).append("\n");
        sb.append("aggro_known=").append(aggroLeft >= 0).append("\n");
        sb.append("aggro_in_wilderness=").append(wildy).append("\n");
        // 2.127 — HOLD YOUR GROUND, AND THE BLANK SAYS WHY. A click that was
        // cancelled and a click that simply did nothing are identical in the
        // game and need opposite repairs, so the state is published rather
        // than inferred: hold_ground_state names which of the four it is, and
        // hold_ground_blocks proves it has ever actually fired. Never watch a
        // number you have not seen move.
        sb.append("hold_ground_state=").append(
                !config.holdGroundEnabled()                        ? "off"
              : (config.holdGroundHotkey() == null
                 || config.holdGroundHotkey().equals(Keybind.NOT_SET)) ? "no_hotkey_set"
              : holdGroundDown                                     ? "held_walk_blocked"
              :                                                      "idle_walk_normal").append("\n");
        sb.append("hold_ground_key_down=").append(holdGroundDown).append("\n");
        sb.append("hold_ground_hotkey=").append(
                config.holdGroundHotkey() == null ? "none" : config.holdGroundHotkey().toString()).append("\n");
        sb.append("hold_ground_blocks=").append(holdGroundBlocks).append("\n");
        sb.append("hold_ground_last_block_ms=").append(holdGroundLastMs).append("\n");
        sb.append("aggro_anchor_a_x=").append(internalSrc && aggroAnchorA != null ? aggroAnchorA.getX() : -1).append("\n");
        sb.append("aggro_anchor_a_y=").append(internalSrc && aggroAnchorA != null ? aggroAnchorA.getY() : -1).append("\n");
        sb.append("aggro_anchor_b_x=").append(internalSrc && aggroAnchorB != null ? aggroAnchorB.getX() : -1).append("\n");
        sb.append("aggro_anchor_b_y=").append(internalSrc && aggroAnchorB != null ? aggroAnchorB.getY() : -1).append("\n");

        return sb.toString();
    }

    // Canvas space -> desktop pixels. Deliberately the same expression used
    // by resolveTile() for the waypoints and by buildClerkState() for the GE
    // boxes: the canvas origin and the canvas offset are both in AWT logical
    // units, so the DPI factor applies once to their sum. There is no
    // resolution branch here by design — the factor is read from the live
    // display, so the answer is already correct for whatever mode is running.
    private int toScreenX(int canvasX, int originX, double scaleX)
    {
        return (int) ((originX + canvasX) * scaleX);
    }

    private int toScreenY(int canvasY, int originY, double scaleY)
    {
        return (int) ((originY + canvasY) * scaleY);
    }

    // Small guarded config reader so one throwing accessor cannot take the
    // whole scene block down with it.
    private boolean cfgFlag(String which)
    {
        try
        {
            switch (which)
            {
                case "camera":    return config.cameraStateEnabled();
                case "canvas":    return config.canvasGeometryEnabled();
                case "hover":     return config.hoverTileEnabled();
                case "waypoints": return config.waypointsEnabled();
                case "aggro":     return config.aggroTimerEnabled();
                default:          return false;
            }
        }
        catch (Throwable t) { return false; }
    }

    // -----------------------------------------------------------------------
    // Read RuneLite's own NPC Aggression Timer (plugin package
    // npcunaggroarea). Its AggressionTimer extends the public Timer infobox
    // class, so getEndTime() gives the exact instant it is counting down to
    // — the number displayed on screen, with RuneLite's calibration already
    // applied. Matched by class simple name rather than by type, because
    // AggressionTimer itself is package-private.
    //
    // Returns { secondsRemaining, foundFlag, uncalibratedFlag }.
    // -----------------------------------------------------------------------
    private long[] readRuneLiteAggroTimer()
    {
        long[] result = new long[]{ -1, 0, 0 };
        try
        {
            if (infoBoxManager == null) return result;
            List<InfoBox> boxes = infoBoxManager.getInfoBoxes();
            if (boxes == null) return result;

            for (InfoBox ib : boxes)
            {
                if (ib == null) continue;
                String cn = ib.getClass().getSimpleName();

                if ("UncalibratedInfobox".equals(cn))
                {
                    result[2] = 1;
                    continue;
                }
                if ("AggressionTimer".equals(cn) && ib instanceof Timer)
                {
                    Instant end = ((Timer) ib).getEndTime();
                    if (end == null) continue;
                    long secs = Duration.between(Instant.now(), end).getSeconds();
                    result[0] = Math.max(0, secs);
                    result[1] = 1;
                }
            }
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid aggro infobox read error: {}", t.getMessage());
        }
        return result;
    }

    // -----------------------------------------------------------------------
    // Waypoint config parsing.
    //
    //   single tile : name:x:y[:plane]
    //   cluster     : name:x1:y1-x2:y2[:plane]
    //
    // Separated by commas, semicolons or newlines. Plane may be omitted to
    // mean "the plane the player is currently on". Names are sanitised to
    // [A-Za-z0-9_] so they can be used directly as key prefixes.
    //
    // The dash is what marks a cluster: name:x:y:plane already occupies four
    // colon-separated fields, so a fifth could not be told apart otherwise.
    //
    // V2.25: sources are the always-on list plus every ENABLED bundle. The
    // combined spec is compared as a whole, so nothing re-parses until the
    // configuration actually changes.
    // -----------------------------------------------------------------------
    // -----------------------------------------------------------------------
    // Plugin v2.65 — Entity sets.
    //
    // Merges the always-on filter box for each family with every enabled
    // set. Guarded on the combined spec exactly as rebuildWaypoints is, so
    // nothing re-parses until the configuration really changes.
    //
    // MERGED, NOT REPLACED. The always-on boxes are the first chunk, so an
    // entry that is genuinely common stays in one place and a duplicate
    // label in a set loses to it rather than shadowing it.
    // -----------------------------------------------------------------------
    private void rebuildEntitySets()
    {
        StringBuilder spec  = new StringBuilder();
        StringBuilder scen  = new StringBuilder();
        StringBuilder npcs  = new StringBuilder();
        StringBuilder itms  = new StringBuilder();
        StringBuilder act   = new StringBuilder();
        StringBuilder avail = new StringBuilder();

        StringBuilder boxs = new StringBuilder();
        StringBuilder wgts = new StringBuilder();
        try { esAppend(scen, config.gameObjectFilter()); } catch (Throwable ignored) { }
        try { esAppend(npcs, config.npcFilter());        } catch (Throwable ignored) { }
        try { esAppend(itms, config.groundItemFilter()); } catch (Throwable ignored) { }
        try { esAppend(boxs, config.itemBoxFilter());    } catch (Throwable ignored) { }
        try { esAppend(wgts, config.widgetList());       } catch (Throwable ignored) { }
        spec.append(scen).append("|").append(npcs).append("|").append(itms)
            .append("|").append(boxs).append("|").append(wgts);

        for (int i = 1; i <= ES_SLOTS; i++)
        {
            try
            {
                String nm = sanitiseKey(setName(i));
                if (nm.isEmpty()) nm = "set" + i;

                boolean on = setEnabled(i);
                if (avail.length() > 0) avail.append(",");
                avail.append(nm).append(on ? ":on" : ":off");

                // 2.68: the guard below compares this spec, so EVERY input
                // that can change the output has to appear in it. A name and
                // an on/off flag for every slot, enabled or not, because a
                // rename shows up in entity_sets_available.
                spec.append("|").append(nm).append(on ? ":on" : ":off");
                if (!on) continue;

                String sc = setScenery(i);
                String np = setNpcs(i);
                String im = setItems(i);
                String bx = setBoxes(i);
                String wp = setWaypoints(i);   // 2.71
                String wg = setWidgets(i);     // 2.83

                // 2.68: the CONTENT, not just the name. Without this, editing
                // a set's filter text changes nothing the guard can see, so
                // the merge never rebuilds and the edit silently never takes
                // effect until something unrelated happens to differ.
                spec.append("=").append(sc).append("&").append(np)
                    .append("&").append(im).append("&").append(bx)
                    .append("&").append(wp).append("&").append(wg);

                esAppend(scen, sc);
                esAppend(npcs, np);
                esAppend(itms, im);
                esAppend(boxs, bx);
                esAppend(wgts, wg);

                if (act.length() > 0) act.append(",");
                act.append(nm);
            }
            catch (Throwable ignored) { }
        }

        // 2.70: ASSIGNED UNCONDITIONALLY. There is deliberately no early
        // return above this point.
        //
        // 2.65 guarded these on a spec string and forgot to put the sets'
        // filter text in it, so edits did not take. 2.68 added the missing
        // inputs, which fixes the instance and leaves the trap: any field
        // added later has to be remembered, and forgetting produces silently
        // stale output instead of an error.
        //
        // The guard bought almost nothing anyway - it read every config
        // field to build its own comparison string, so the reads it was
        // meant to skip happened regardless.
        esScenery   = scen.toString();
        esNpcs      = npcs.toString();
        esItems     = itms.toString();
        esBoxes     = boxs.toString();
        // 2.108: the high alch button is ALWAYS in the merged list. Appended
        // rather than built separately so it travels the one widget path -
        // same desktop-pixel conversion, same _state vocabulary, and it shows
        // up in /widgets for free. Appended LAST and only if absent, so a
        // label the operator wrote themselves still wins and is not reported
        // as a duplicate rejection.
        if (wgts.indexOf("high_alch=") < 0)
        {
            if (wgts.length() > 0) wgts.append(",");
            wgts.append(WG_BUILTIN_HIGH_ALCH);
        }
        // 2.121 - and the 28 inventory slots, on the same terms: appended
        // last, skipped if the operator has written inv_1 themselves, so a
        // hand-written label still wins and is not reported as a duplicate.
        if (wgts.indexOf("inv_1=") < 0)
        {
            if (wgts.length() > 0) wgts.append(",");
            wgts.append(wgBuiltinInventory());
        }
        // 2.137: and the 29 interface widgets the suite clicks, on the same
        // terms once more - but filtered PER LABEL rather than all-or-nothing.
        // high_alch and inv_1 are each a single decision; this is 29 of them,
        // and hand-writing one tab must not suppress the other 28.
        //
        // GATED, unlike the two above, because it is not free: 29 widgets is
        // ~460 fields on /state every tick, and a machine that only flips uses
        // three of them. Default ON - Josh asked for them hard-coded - so an
        // existing VM gains them on a pull and a flipping VM can opt out.
        boolean wantBuiltinInterface = true;
        try { wantBuiltinInterface = config.widgetBuiltinsEnabled(); }
        catch (Throwable ignored) { }
        if (wantBuiltinInterface)
        {
            for (String entry : wgBuiltinInterface().split(","))
            {
                int eq = entry.indexOf('=');
                if (eq <= 0) continue;
                if (wgts.indexOf(entry.substring(0, eq) + "=") >= 0) continue;
                if (wgts.length() > 0) wgts.append(",");
                wgts.append(entry);
            }
        }
        esWidgets   = wgts.toString();
        esActive    = act.toString();
        esAvailable = avail.toString();

        // A duplicate label matches nothing forever while looking configured,
        // because selectResults() skips a label it has already emitted. Same
        // for anything past parseEntityFilter's 24-entry cap. Both are
        // reported rather than left to look like an empty area.
        //
        // 2.70: this half IS still guarded, because it exists to write a log
        // line and repeating that every tick would bury everything else. The
        // asymmetry is the point - if this guard is ever wrong the cost is a
        // stale warning, never stale data.
        String raw = spec.toString();
        if (raw.equals(esSpecRaw)) return;
        esSpecRaw = raw;

        StringBuilder bad = new StringBuilder();
        esCheck(bad, "scenery", esScenery);
        esCheck(bad, "npc",     esNpcs);
        esCheck(bad, "item",    esItems);
        esCheck(bad, "carried", esBoxes);
        esConflicts = bad.toString();

        log.info("GEVisualAid v{} entity sets active [{}]", PLUGIN_OUTPUT_VERSION, esActive);
        if (!esConflicts.isEmpty())
            log.warn("GEVisualAid entity set problems: {}", esConflicts);
    }

    private void esOff(StringBuilder sb, String family)
    {
        if (sb.length() > 0) sb.append(",");
        sb.append(family);
    }

    private void esAppend(StringBuilder sb, String chunk)
    {
        if (chunk == null || chunk.trim().isEmpty()) return;
        if (sb.length() > 0) sb.append(",");
        sb.append(chunk.trim());
    }

    // Labels are read the same way parseEntityFilter reads them, so what is
    // reported here is what that method will actually do.
    private void esCheck(StringBuilder bad, String family, String merged)
    {
        List<String> seen = new ArrayList<>();
        int n = 0;
        for (String tok : merged.split("[,;\r\n]+"))
        {
            tok = tok.trim();
            if (tok.isEmpty()) continue;
            n++;
            int eq = tok.indexOf('=');
            if (eq <= 0) continue;
            String lab = tok.substring(0, eq).trim();
            int colon = lab.lastIndexOf(':');
            if (colon > 0 && colon < lab.length() - 1
                    && lab.substring(colon + 1).trim().matches("\\d+"))
                lab = lab.substring(0, colon).trim();
            lab = sanitiseKey(lab);
            if (lab.isEmpty()) continue;
            if (seen.contains(lab))
            {
                if (bad.length() > 0) bad.append(",");
                bad.append(family).append("_duplicate_label:").append(lab);
            }
            else seen.add(lab);
        }
        if (n > ES_FILTER_CAP)
        {
            if (bad.length() > 0) bad.append(",");
            bad.append(family).append("_overflow:").append(n).append("/").append(ES_FILTER_CAP);
        }
    }

    // Config accessors for the ten entity set slots. Static declarations mean
    // a switch rather than a loop, exactly as with the waypoint bundles.
    private boolean setEnabled(int i)
    {
        switch (i)
        {
            case 1:  return config.set1Enabled();
            case 2:  return config.set2Enabled();
            case 3:  return config.set3Enabled();
            case 4:  return config.set4Enabled();
            case 5:  return config.set5Enabled();
            case 6:  return config.set6Enabled();
            case 7:  return config.set7Enabled();
            case 8:  return config.set8Enabled();
            case 9:  return config.set9Enabled();
            case 10: return config.set10Enabled();
        }
        return false;
    }

    private String setName(int i)
    {
        switch (i)
        {
            case 1:  return config.set1Name();
            case 2:  return config.set2Name();
            case 3:  return config.set3Name();
            case 4:  return config.set4Name();
            case 5:  return config.set5Name();
            case 6:  return config.set6Name();
            case 7:  return config.set7Name();
            case 8:  return config.set8Name();
            case 9:  return config.set9Name();
            case 10: return config.set10Name();
        }
        return "";
    }

    private String setScenery(int i)
    {
        switch (i)
        {
            case 1:  return config.set1Scenery();
            case 2:  return config.set2Scenery();
            case 3:  return config.set3Scenery();
            case 4:  return config.set4Scenery();
            case 5:  return config.set5Scenery();
            case 6:  return config.set6Scenery();
            case 7:  return config.set7Scenery();
            case 8:  return config.set8Scenery();
            case 9:  return config.set9Scenery();
            case 10: return config.set10Scenery();
        }
        return "";
    }

    private String setNpcs(int i)
    {
        switch (i)
        {
            case 1:  return config.set1Npcs();
            case 2:  return config.set2Npcs();
            case 3:  return config.set3Npcs();
            case 4:  return config.set4Npcs();
            case 5:  return config.set5Npcs();
            case 6:  return config.set6Npcs();
            case 7:  return config.set7Npcs();
            case 8:  return config.set8Npcs();
            case 9:  return config.set9Npcs();
            case 10: return config.set10Npcs();
        }
        return "";
    }

    private String setItems(int i)
    {
        switch (i)
        {
            case 1:  return config.set1Items();
            case 2:  return config.set2Items();
            case 3:  return config.set3Items();
            case 4:  return config.set4Items();
            case 5:  return config.set5Items();
            case 6:  return config.set6Items();
            case 7:  return config.set7Items();
            case 8:  return config.set8Items();
            case 9:  return config.set9Items();
            case 10: return config.set10Items();
        }
        return "";
    }

    private String setWaypoints(int i)
    {
        switch (i)
        {
            case 1:  return config.set1Waypoints();
            case 2:  return config.set2Waypoints();
            case 3:  return config.set3Waypoints();
            case 4:  return config.set4Waypoints();
            case 5:  return config.set5Waypoints();
            case 6:  return config.set6Waypoints();
            case 7:  return config.set7Waypoints();
            case 8:  return config.set8Waypoints();
            case 9:  return config.set9Waypoints();
            case 10: return config.set10Waypoints();
        }
        return "";
    }

    // 2.83: widgets are a per-set field like the rest. Josh: "theres no way
    // of me splitting them up between flipping, skilling or general use."
    // General use stays in the always-on Widgets box - the inventory, the
    // orbs, the tabs are wanted whatever is running - and an activity's own
    // go in its set, exactly as its scenery already does.
    private String setWidgets(int i)
    {
        switch (i)
        {
            case 1:  return config.set1Widgets();
            case 2:  return config.set2Widgets();
            case 3:  return config.set3Widgets();
            case 4:  return config.set4Widgets();
            case 5:  return config.set5Widgets();
            case 6:  return config.set6Widgets();
            case 7:  return config.set7Widgets();
            case 8:  return config.set8Widgets();
            case 9:  return config.set9Widgets();
            case 10: return config.set10Widgets();
        }
        return "";
    }

    private String setBoxes(int i)
    {
        switch (i)
        {
            case 1:  return config.set1Boxes();
            case 2:  return config.set2Boxes();
            case 3:  return config.set3Boxes();
            case 4:  return config.set4Boxes();
            case 5:  return config.set5Boxes();
            case 6:  return config.set6Boxes();
            case 7:  return config.set7Boxes();
            case 8:  return config.set8Boxes();
            case 9:  return config.set9Boxes();
            case 10: return config.set10Boxes();
        }
        return "";
    }

    // Plugin v2.65 — exclusive activation by name, for a script's startup.
    //
    // An unknown name changes NOTHING. Turning every set off because of a
    // typo would leave the caller scanning for nothing at all, which is the
    // failure this whole feature exists to prevent.
    private String activateEntitySet(String want)
    {
        String w = sanitiseKey(want == null ? "" : want.trim()).toLowerCase();

        List<String> names = new ArrayList<>();
        int hit = -1;
        for (int i = 1; i <= ES_SLOTS; i++)
        {
            String nm;
            try { nm = sanitiseKey(setName(i)); } catch (Throwable t) { nm = ""; }
            if (nm.isEmpty()) nm = "set" + i;
            names.add(nm);
            if (hit < 0 && nm.toLowerCase().equals(w)) hit = i;
        }

        boolean clear = w.isEmpty() || w.equals("none") || w.equals("off");
        if (!clear && hit < 0)
            return "no entity set named '" + want + "' - nothing changed. available: "
                    + String.join(",", names) + "\n";

        synchronized (pendingConfig)
        {
            for (int i = 1; i <= ES_SLOTS; i++)
                pendingConfig.add(new String[]{ "set" + i + "Enabled",
                        (!clear && i == hit) ? "true" : "false" });
        }
        return clear ? "queued entityset=none - all sets off\n"
                     : "queued entityset=" + names.get(hit - 1)
                         + " (slot " + hit + "), all other sets off\n";
    }

    private void rebuildWaypoints()
    {
        StringBuilder combined = new StringBuilder();
        StringBuilder active   = new StringBuilder();
        List<String>  sources  = new ArrayList<>();   // parallel: bundle name per chunk
        List<String>  chunks   = new ArrayList<>();

        try
        {
            String always = config.waypointList();
            if (always != null && !always.trim().isEmpty())
            {
                chunks.add(always);
                sources.add("");
                combined.append("|").append(always);
            }
        }
        catch (Throwable ignored) { }

        for (int i = 1; i <= WP_BUNDLE_SLOTS; i++)
        {
            try
            {
                if (!bundleEnabled(i)) continue;
                String list = bundleWaypoints(i);
                if (list == null || list.trim().isEmpty()) continue;
                String bname = sanitiseKey(bundleName(i));
                if (bname.isEmpty()) bname = "bundle" + i;
                chunks.add(list);
                sources.add(bname);
                combined.append("|").append(bname).append("=").append(list);
                if (active.length() > 0) active.append(",");
                active.append(bname);
            }
            catch (Throwable ignored) { }
        }

        // 2.71: an ENABLED ENTITY SET is a third source, so an activity's
        // positioning can live with its scenery instead of in a separately
        // toggled bundle that has to be kept in agreement. Bundles above
        // are untouched; this adds to them rather than replacing them, and
        // a name defined twice still resolves first-wins with the clash
        // reported in waypoint_name_conflicts.
        for (int i = 1; i <= ES_SLOTS; i++)
        {
            try
            {
                if (!setEnabled(i)) continue;
                String list = setWaypoints(i);
                if (list == null || list.trim().isEmpty()) continue;
                String sname = sanitiseKey(setName(i));
                if (sname.isEmpty()) sname = "set" + i;
                chunks.add(list);
                sources.add(sname);
                combined.append("|set:").append(sname).append("=").append(list);
                if (active.length() > 0) active.append(",");
                active.append(sname);
            }
            catch (Throwable ignored) { }
        }

        String spec = combined.toString();
        if (spec.equals(waypointSpecRaw)) return;
        waypointSpecRaw = spec;

        wpNames.clear();
        wpCoords.clear();
        wpBundle.clear();
        wpConflicts.clear();
        wpActiveBundles = active.toString();

        for (int ci = 0; ci < chunks.size(); ci++)
            parseChunk(chunks.get(ci), sources.get(ci));

        log.info("GEVisualAid v2.25 parsed {} waypoint(s) from bundles [{}]: {}",
                wpNames.size(), wpActiveBundles, wpNames);
        if (!wpConflicts.isEmpty())
            log.warn("GEVisualAid waypoint name collisions (first wins): {}", wpConflicts);
    }

    private void parseChunk(String spec, String bundle)
    {
        for (String tok : spec.split("[,;\r\n]+"))
        {
            tok = tok.trim();
            if (tok.isEmpty()) continue;
            String[] p = tok.split(":");
            if (p.length < 3) continue;
            try
            {
                String name = sanitiseKey(p[0].trim());
                if (name.isEmpty()) continue;
                if (wpNames.contains(name))
                {
                    if (!wpConflicts.contains(name)) wpConflicts.add(name);
                    continue;                       // first definition wins
                }

                int x1, y1, x2, y2, pl = -1;
                String midField = p[2].trim();

                if (midField.indexOf('-') > 0 && p.length >= 4)
                {
                    // cluster: name:x1:y1-x2:y2[:plane]
                    int dash = midField.indexOf('-');
                    x1 = Integer.parseInt(p[1].trim());
                    y1 = Integer.parseInt(midField.substring(0, dash).trim());
                    x2 = Integer.parseInt(midField.substring(dash + 1).trim());
                    y2 = Integer.parseInt(p[3].trim());
                    if (p.length >= 5 && !p[4].trim().isEmpty())
                        pl = Integer.parseInt(p[4].trim());

                    int lox = Math.min(x1, x2), hix = Math.max(x1, x2);
                    int loy = Math.min(y1, y2), hiy = Math.max(y1, y2);
                    long area = (long) (hix - lox + 1) * (hiy - loy + 1);
                    if (area > WP_MAX_CLUSTER_TILES)
                    {
                        log.warn("GEVisualAid cluster '{}' is {} tiles, cap is {} — skipped",
                                name, area, WP_MAX_CLUSTER_TILES);
                        continue;
                    }
                    wpNames.add(name);
                    wpCoords.add(new int[]{ lox, loy, hix, hiy, pl, 1 });
                    wpBundle.add(bundle);
                }
                else
                {
                    // single tile: name:x:y[:plane]
                    x1 = Integer.parseInt(p[1].trim());
                    y1 = Integer.parseInt(midField);
                    if (p.length >= 4 && !p[3].trim().isEmpty())
                        pl = Integer.parseInt(p[3].trim());
                    wpNames.add(name);
                    wpCoords.add(new int[]{ x1, y1, x1, y1, pl, 0 });
                    wpBundle.add(bundle);
                }
            }
            catch (Exception ignored) { }
            if (wpNames.size() >= 64) break;         // sanity cap
        }
    }

    // Config accessors for the ten bundle slots. Static declarations mean a
    // switch rather than anything dynamic.
    private boolean bundleEnabled(int i)
    {
        switch (i)
        {
            case 1:  return config.bundle1Enabled();
            case 2:  return config.bundle2Enabled();
            case 3:  return config.bundle3Enabled();
            case 4:  return config.bundle4Enabled();
            case 5:  return config.bundle5Enabled();
            case 6:  return config.bundle6Enabled();
            case 7:  return config.bundle7Enabled();
            case 8:  return config.bundle8Enabled();
            case 9:  return config.bundle9Enabled();
            case 10: return config.bundle10Enabled();
            default: return false;
        }
    }

    private String bundleName(int i)
    {
        switch (i)
        {
            case 1:  return config.bundle1Name();
            case 2:  return config.bundle2Name();
            case 3:  return config.bundle3Name();
            case 4:  return config.bundle4Name();
            case 5:  return config.bundle5Name();
            case 6:  return config.bundle6Name();
            case 7:  return config.bundle7Name();
            case 8:  return config.bundle8Name();
            case 9:  return config.bundle9Name();
            case 10: return config.bundle10Name();
            default: return "";
        }
    }

    private String bundleWaypoints(int i)
    {
        switch (i)
        {
            case 1:  return config.bundle1Waypoints();
            case 2:  return config.bundle2Waypoints();
            case 3:  return config.bundle3Waypoints();
            case 4:  return config.bundle4Waypoints();
            case 5:  return config.bundle5Waypoints();
            case 6:  return config.bundle6Waypoints();
            case 7:  return config.bundle7Waypoints();
            case 8:  return config.bundle8Waypoints();
            case 9:  return config.bundle9Waypoints();
            case 10: return config.bundle10Waypoints();
            default: return "";
        }
    }

    private String sanitiseKey(String s)
    {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++)
        {
            char c = s.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '_')
                out.append(c);
            else if (c == ' ' || c == '-')
                out.append('_');
        }
        return out.toString();
    }

    // -----------------------------------------------------------------------
    // World tile -> absolute desktop pixels.
    //
    // Returns { state, box } where box is null unless state is "ok", and
    // box is { centreX, centreY, x1, y1, x2, y2 } in real screen pixels.
    // The LocalPoint is taken from the Tile object rather than constructed,
    // which keeps this working across the WorldView API changes, and the
    // scene bounds are read from the tile array itself rather than assuming
    // 104x104 (extended scenes change that).
    // -----------------------------------------------------------------------
    private Object[] resolveTile(WorldView wv, int worldX, int worldY, int plane,
                                 boolean canvasOk, int ox, int oy, double dsx, double dsy,
                                 Rectangle clip)
    {
        return resolveTile(wv, worldX, worldY, plane, canvasOk, ox, oy, dsx, dsy, clip, false);
    }

    // 2.76: liftToItems raises the box to where the ITEM is actually drawn.
    //
    // Josh, on the Pollnivneach mark that sits on a table: "not the mark, a
    // section of the green ground highlighted by the agility plugin below
    // it... most of them are fine and work well, but this one is a table so
    // it keeps clicking under it."
    //
    // A tile polygon is at FLOOR level. An item resting on a table renders
    // a long way above its own tile - his screenshot has the reported click
    // at 2140,1059 with the mark sprite about two hundred pixels higher. The
    // box was never wrong about WHICH tile, only about where on the screen
    // that tile's contents are.
    //
    // Tile.getItemLayer().getHeight() is the offset the client itself draws
    // the item at, so localToCanvas with that height gives the real point.
    // The whole box is shifted by the difference, which keeps the tile's
    // shape and size and only moves it up.
    //
    // OFF by default. Only callers clicking something LYING on a tile want
    // this; an obstacle's box must not jump because a bone happens to be on
    // the same square.
    private Object[] resolveTile(WorldView wv, int worldX, int worldY, int plane,
                                 boolean canvasOk, int ox, int oy, double dsx, double dsy,
                                 Rectangle clip, boolean liftToItems)
    {
        Tile[][][] tiles;
        try { tiles = wv.getScene().getTiles(); }
        catch (Throwable t) { return new Object[]{ "no_scene", null }; }
        if (tiles == null || plane < 0 || plane >= tiles.length)
            return new Object[]{ "offscene", null };

        int sx = worldX - wv.getBaseX();
        int sy = worldY - wv.getBaseY();
        if (sx < 0 || sx >= tiles[plane].length)      return new Object[]{ "offscene", null };
        if (sy < 0 || sy >= tiles[plane][sx].length)  return new Object[]{ "offscene", null };

        Tile t = tiles[plane][sx][sy];
        if (t == null) return new Object[]{ "not_loaded", null };

        LocalPoint lp = t.getLocalLocation();
        if (lp == null) return new Object[]{ "not_loaded", null };

        net.runelite.api.Point c = Perspective.localToCanvas(client, lp, plane);
        if (c == null) return new Object[]{ "offscreen", null };
        if (!canvasOk) return new Object[]{ "no_canvas", null };

        // 2.77: ASK THE CLIENT FOR THE ITEM'S OWN CLICKBOX. Josh: "so that
        // it just draws the clickbox around the mark of grace... give us
        // exact coordinates, not just lets guess based of the floor etc."
        //
        // Exactly right, and 2.76 was still a guess - a better one, but a
        // tile polygon shoved upwards. ItemLayer extends TileObject, which
        // has getClickbox(): the same shape the client tests the mouse
        // against, and the same one the scenery path here has used all
        // along. No derivation, no assumption about item height.
        //
        // The clickbox covers everything ON that tile, since the game
        // stacks a pile into one layer. For a mark of grace lying by
        // itself that is the mark; on a tile with three other drops it is
        // the pile, which is still the thing a click will hit.
        //
        // "ok" means the box came from the clickbox. "ok_tile" means we
        // fell back to geometry, so a wrong click there is a different
        // problem - the two must not be reported as one.
        if (liftToItems)
        {
            try
            {
                net.runelite.api.ItemLayer il = t.getItemLayer();
                if (il != null)
                {
                    int[] cb = shapeBox(il.getClickbox(), canvasOk, ox, oy, dsx, dsy, clip);
                    if (cb != null) return new Object[]{ "ok", cb };
                }
            }
            catch (Throwable ignored) { }   // fall through to the geometry
        }

        // 2.76: no clickbox to be had, so fall back to the tile polygon
        // raised by however far above the floor the item is drawn. Zero
        // for anything at ground level, which is nearly everything.
        int lift = 0;
        if (liftToItems)
        {
            try
            {
                net.runelite.api.ItemLayer il = t.getItemLayer();
                if (il != null && il.getHeight() != 0)
                {
                    net.runelite.api.Point ch =
                            Perspective.localToCanvas(client, lp, plane, il.getHeight());
                    if (ch != null) lift = ch.getY() - c.getY();
                }
            }
            catch (Throwable ignored) { }   // no lift is the safe answer
        }

        int cy = c.getY() + lift;

        // V2.26: localToCanvas happily returns coordinates outside the
        // window, so an explicit viewport test is what actually decides
        // whether this tile is on screen. 2.76: tested at the LIFTED point,
        // because that is the one we are going to click.
        if (clip != null && !clip.contains(c.getX(), cy))
            return new Object[]{ "offscreen", null };

        Polygon poly = Perspective.getCanvasTilePoly(client, lp);
        Rectangle r  = poly != null
                ? poly.getBounds()
                : new Rectangle(c.getX() - 16, c.getY() - 16, 32, 32);
        if (lift != 0) r = new Rectangle(r.x, r.y + lift, r.width, r.height);

        // V2.24: largest axis-aligned rectangle that fits inside the tile
        // polygon, computed in canvas space then converted like everything
        // else. Null when the tile is too small on screen to hold one.
        int[] inner = inscribedBox(poly, c.getX(), cy, r, clip);

        int[] box = new int[]{
                (int) ((ox + c.getX())            * dsx),
                (int) ((oy + cy)                  * dsy),
                (int) ((ox + r.x)                 * dsx),
                (int) ((oy + r.y)                 * dsy),
                (int) ((ox + r.x + r.width)       * dsx),
                (int) ((oy + r.y + r.height)      * dsy),
                inner != null ? (int) ((ox + inner[0]) * dsx) : -1,
                inner != null ? (int) ((oy + inner[1]) * dsy) : -1,
                inner != null ? (int) ((ox + inner[2]) * dsx) : -1,
                inner != null ? (int) ((oy + inner[3]) * dsy) : -1
        };
        // 2.77: a caller that wanted the ITEM and got geometry instead is
        // told so. Everything else still gets plain "ok" as before.
        return new Object[]{ liftToItems ? "ok_tile" : "ok", box };
    }

    // -----------------------------------------------------------------------
    // Agility integration (V2.40).
    // -----------------------------------------------------------------------
    private boolean linkAgility()
    {
        if (agPlugin != null && agObstacles != null) return true;
        if (agLinkTried && agPlugin == null) return false;
        agLinkTried = true;

        try
        {
            for (Plugin p : pluginManager.getPlugins())
            {
                if (p == null) continue;
                if (!"AgilityPlugin".equals(p.getClass().getSimpleName())) continue;
                agPlugin = p;
                break;
            }
            if (agPlugin == null)
            {
                log.info("GEVisualAid: Agility plugin not found");
                return false;
            }

            Class<?> pc = agPlugin.getClass();
            agObstacles = pc.getMethod("getObstacles");
            agMarks     = pc.getMethod("getMarksOfGrace");

            try { agLevel   = pc.getMethod("getAgilityLevel"); } catch (Throwable ignored) { }
            try { agSession = pc.getMethod("getSession");      } catch (Throwable ignored) { }
            // Package-private getter — the only member here that needs it.
            try { agStick = pc.getDeclaredMethod("getStickTile"); agStick.setAccessible(true); }
            catch (Throwable ignored) { }

            ClassLoader cl = pc.getClassLoader();
            try
            {
                Class<?> ob = cl.loadClass("net.runelite.client.plugins.agility.Obstacle");
                agShortcut = ob.getDeclaredMethod("getShortcut");
                agShortcut.setAccessible(true);
            }
            catch (Throwable ignored) { }

            try
            {
                Class<?> obs = cl.loadClass("net.runelite.client.plugins.agility.Obstacles");
                java.lang.reflect.Field f = obs.getDeclaredField("TRAP_OBSTACLE_IDS");
                f.setAccessible(true);
                Object v = f.get(null);
                if (v instanceof java.util.Set) agTrapIds = (java.util.Set<?>) v;
            }
            catch (Throwable ignored) { }

            log.info("GEVisualAid: linked to Agility plugin");
            return true;
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid Agility link failed: {}", t.getMessage());
            agPlugin = null;
            return false;
        }
    }

    // Shape (object clickbox / convex hull) -> the standard ten-int box in
    // desktop pixels, or null when it will not fit on screen.
    private int[] shapeBox(Shape shape, boolean canvasOk, int ox, int oy,
                           double dsx, double dsy, Rectangle clip)
    {
        try
        {
            if (shape == null || !canvasOk) return null;
            Rectangle hb = shape.getBounds();
            if (hb.width <= 0 || hb.height <= 0) return null;

            int cx = hb.x + hb.width  / 2;
            int cy = hb.y + hb.height / 2;
            int[] inner = inscribedBox(shape, cx, cy, hb, clip);
            if (inner == null) return null;

            return new int[]{
                    (int) ((ox + cx)               * dsx),
                    (int) ((oy + cy)               * dsy),
                    (int) ((ox + hb.x)             * dsx),
                    (int) ((oy + hb.y)             * dsy),
                    (int) ((ox + hb.x + hb.width)  * dsx),
                    (int) ((oy + hb.y + hb.height) * dsy),
                    (int) ((ox + inner[0])         * dsx),
                    (int) ((oy + inner[1])         * dsy),
                    (int) ((ox + inner[2])         * dsx),
                    (int) ((oy + inner[3])         * dsy)
            };
        }
        catch (Throwable t) { return null; }
    }

    // -----------------------------------------------------------------------
    // Easy Blast Furnace integration (V2.45).
    // -----------------------------------------------------------------------
    private boolean linkBlastFurnace()
    {
        if (bfHandler != null && bfGetSteps != null) return true;
        if (bfLinkTried && bfPlugin == null) return false;
        bfLinkTried = true;

        try
        {
            for (Plugin p : pluginManager.getPlugins())
            {
                if (p == null) continue;
                if (!"EasyBlastFurnacePlugin".equals(p.getClass().getSimpleName())) continue;
                bfPlugin = p;
                break;
            }
            if (bfPlugin == null)
            {
                log.info("GEVisualAid: Easy Blast Furnace not installed");
                return false;
            }

            Class<?> pc = bfPlugin.getClass();
            try { bfEnabled = pc.getMethod("isEnabled"); } catch (Throwable ignored) { }

            java.lang.reflect.Field fh = pc.getDeclaredField("methodHandler");
            fh.setAccessible(true);
            bfHandler = fh.get(bfPlugin);

            java.lang.reflect.Field fo = pc.getDeclaredField("objectManager");
            fo.setAccessible(true);
            bfObjects = fo.get(bfPlugin);

            if (bfHandler == null) { bfLinkTried = false; return false; }   // not started yet

            bfGetSteps  = bfHandler.getClass().getMethod("getSteps");
            bfGetMethod = bfHandler.getClass().getMethod("getMethod");
            if (bfObjects != null)
                bfObjGet = bfObjects.getClass().getMethod("get", int.class);

            ClassLoader cl = pc.getClassLoader();
            bfTooltip = cl.loadClass("com.toofifty.easyblastfurnace.steps.MethodStep")
                    .getMethod("getTooltip");
            try { bfItemIds = cl.loadClass("com.toofifty.easyblastfurnace.steps.ItemStep")
                    .getMethod("getItemIds"); } catch (Throwable ignored) { }
            try { bfObjectId = cl.loadClass("com.toofifty.easyblastfurnace.steps.ObjectStep")
                    .getMethod("getObjectId"); } catch (Throwable ignored) { }
            try { bfWidgetId = cl.loadClass("com.toofifty.easyblastfurnace.steps.WidgetStep")
                    .getMethod("getPackedWidgetId"); } catch (Throwable ignored) { }
            try { bfWorldPoint = cl.loadClass("com.toofifty.easyblastfurnace.steps.TileStep")
                    .getMethod("getWorldPoint"); } catch (Throwable ignored) { }

            log.info("GEVisualAid: linked to Easy Blast Furnace");
            return true;
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid Blast Furnace link failed: {}", t.getMessage());
            bfPlugin = null;
            return false;
        }
    }

    // -----------------------------------------------------------------------
    // Sailing integration (V2.49).
    // -----------------------------------------------------------------------
    private boolean linkSailing()
    {
        if (slTracker != null && slGetBoat != null) return true;
        if (slLinkTried && slTracker == null) return false;
        slLinkTried = true;

        try
        {
            Object plugin = null;
            for (Plugin p : pluginManager.getPlugins())
            {
                if (p == null) continue;
                if (!"SailingPlugin".equals(p.getClass().getSimpleName())) continue;
                plugin = p;
                break;
            }
            if (plugin == null)
            {
                slLinkError = "no SailingPlugin class among the loaded plugins";
                log.info("GEVisualAid: Sailing plugin not installed");
                return false;
            }

            // BoatTracker is a Guice singleton, reached through the plugin's
            // injector rather than a field on the plugin itself.
            ClassLoader cl = plugin.getClass().getClassLoader();
            Class<?> btc = cl.loadClass("com.duckblade.osrs.sailing.features.util.BoatTracker");

            java.lang.reflect.Field inj = Plugin.class.getDeclaredField("injector");
            inj.setAccessible(true);
            Object injector = inj.get(plugin);
            if (injector == null) { slLinkTried = false; return false; }

            // V2.51: look getInstance up on the Injector INTERFACE, not on
            // the runtime class. injector.getClass() is Guice's internal
            // com.google.inject.internal.InjectorImpl, which is not
            // accessible from this package - so although getInstance is
            // public, invoking it threw:
            //   "cannot access a member of class InjectorImpl with
            //    modifiers public"
            // and the whole sailing link failed with a message that read
            // like a missing class rather than an access problem.
            // The field's declared type IS the public interface, so taking
            // the method from there is both correct and version-proof.
            java.lang.reflect.Method getInst = inj.getType()
                    .getMethod("getInstance", Class.class);
            slTracker = getInst.invoke(injector, btc);
            if (slTracker == null) { slLinkTried = false; return false; }

            slGetBoat = btc.getMethod("getBoat");

            Class<?> bc = cl.loadClass("com.duckblade.osrs.sailing.model.Boat");
            slHull     = bc.getMethod("getHull");
            slHelm     = bc.getMethod("getHelm");
            slMast     = bc.getMethod("getSailMast");
            slCargo    = bc.getMethod("getCargoHold");
            slHooks    = bc.getMethod("getSalvagingHooks");
            slCapacity = bc.getMethod("getCargoCapacity");
            slHullTier = bc.getMethod("getHullTier");
            slSizeCls  = bc.getMethod("getSizeClass");
            try { slHookTier = bc.getMethod("getSalvagingHookTiers"); } catch (Throwable ignored) { }

            // V2.50: CargoHoldTracker, for the used/max figures its overlay
            // draws. Both methods are private, hence setAccessible.
            try
            {
                Class<?> chc = cl.loadClass(
                        "com.duckblade.osrs.sailing.features.facilities.CargoHoldTracker");
                slCargoTracker = getInst.invoke(injector, chc);
                if (slCargoTracker != null)
                {
                    slUsedCap = chc.getDeclaredMethod("usedCapacity");
                    slUsedCap.setAccessible(true);
                    slMaxCap = chc.getDeclaredMethod("maxCapacity");
                    slMaxCap.setAccessible(true);
                }
            }
            catch (Throwable t)
            {
                log.info("GEVisualAid: cargo hold count unavailable: {}", t.getMessage());
                slCargoTracker = null;
            }

            slLinkError = "";
            log.info("GEVisualAid: linked to Sailing plugin");
            return true;
        }
        catch (Throwable t)
        {
            slLinkError = t.getClass().getSimpleName() + ": " + t.getMessage();
            log.warn("GEVisualAid Sailing link failed: {}", t.getMessage());
            slTracker = null;
            return false;
        }
    }

    private void appendSailing(StringBuilder sb, WorldView wv, WorldPoint playerLoc,
                               int playerYaw, boolean canvasOk,
                               int ox, int oy, double dsx, double dsy, Rectangle clip)
    {
        boolean linked = false;
        try { linked = (slTracker != null && slGetBoat != null) || linkSailing(); }
        catch (Throwable ignored) { }

        sb.append("sail_plugin_found=").append(linked).append("\n");
        // Newlines would break the key=value format the consumers parse.
        sb.append("sail_link_error=")
          .append(linked ? "" : slLinkError.replace('\n', ' ').replace('\r', ' '))
          .append("\n");
        if (!linked) { sb.append("sail_aboard=false\nsail_hook_count=0\n"); return; }

        Object boat = null;
        try { boat = slGetBoat.invoke(slTracker); } catch (Throwable ignored) { }
        sb.append("sail_aboard=").append(boat != null).append("\n");
        if (boat == null) { sb.append("sail_hook_count=0\n"); return; }

        try
        {
            sb.append("sail_hull_tier=").append(safeStr(slHullTier, boat)).append("\n");
            sb.append("sail_size_class=").append(safeStr(slSizeCls, boat)).append("\n");

            int cap = -1;
            try { cap = (Integer) slCapacity.invoke(boat); } catch (Throwable ignored) { }

            // V2.50: prefer the plugin's own maxCapacity(), falling back to
            // the boat model, then the used count from the same source.
            int used = -1;
            if (slCargoTracker != null)
            {
                try
                {
                    Object mx = slMaxCap.invoke(slCargoTracker);
                    if (mx instanceof Integer && (Integer) mx >= 0) cap = (Integer) mx;
                }
                catch (Throwable ignored) { }
                try
                {
                    Object u = slUsedCap.invoke(slCargoTracker);
                    if (u instanceof Integer) used = (Integer) u;
                }
                catch (Throwable ignored) { }
            }

            sb.append("sail_cargo_capacity=").append(cap).append("\n");
            // -1 means the plugin does not know either — its overlay shows
            // "???" in the same situation. Not an error.
            sb.append("sail_cargo_used=").append(used).append("\n");
            sb.append("sail_cargo_free=")
              .append(used >= 0 && cap >= 0 ? Math.max(0, cap - used) : -1).append("\n");
            sb.append("sail_cargo_percent=")
              .append(used >= 0 && cap > 0 ? (used * 100 / cap) : -1).append("\n");
            sb.append("sail_cargo_full=").append(used >= 0 && cap > 0 && used >= cap).append("\n");
            sb.append("sail_cargo_known=").append(used >= 0).append("\n");

            // ---- named single facilities ----
            emitSailFacility(sb, "sail_cargo",  slCargo, boat, wv, playerLoc, playerYaw,
                    canvasOk, ox, oy, dsx, dsy, clip);
            emitSailFacility(sb, "sail_helm",   slHelm,  boat, wv, playerLoc, playerYaw,
                    canvasOk, ox, oy, dsx, dsy, clip);
            emitSailFacility(sb, "sail_mast",   slMast,  boat, wv, playerLoc, playerYaw,
                    canvasOk, ox, oy, dsx, dsy, clip);
            emitSailFacility(sb, "sail_hull",   slHull,  boat, wv, playerLoc, playerYaw,
                    canvasOk, ox, oy, dsx, dsy, clip);

            // ---- salvaging hooks, with occupancy ----
            List<Object> hooks = new ArrayList<>();
            try
            {
                Object hs = slHooks.invoke(boat);
                if (hs instanceof java.util.Collection)
                    for (Object h : (java.util.Collection<?>) hs) if (h != null) hooks.add(h);
            }
            catch (Throwable ignored) { }

            // Stable left-to-right ordering by world position, so a hook does
            // not change index between ticks the way set iteration would.
            hooks.sort((a, b) ->
            {
                WorldPoint wa = objWorld(a), wbp = objWorld(b);
                if (wa == null || wbp == null) return 0;
                int c = Integer.compare(wa.getX(), wbp.getX());
                return c != 0 ? c : Integer.compare(wa.getY(), wbp.getY());
            });

            String tiers = "";
            try
            {
                if (slHookTier != null)
                {
                    Object t = slHookTier.invoke(boat);
                    if (t != null) tiers = t.toString();
                }
            }
            catch (Throwable ignored) { }
            sb.append("sail_hook_tiers=").append(tiers).append("\n");
            sb.append("sail_hook_count=").append(hooks.size()).append("\n");

            int free = 0;
            for (int i = 0; i < hooks.size() && i < 6; i++)
            {
                String k = "sail_hook_" + i + "_";
                boolean occupied = emitSailObject(sb, k, hooks.get(i), wv, playerLoc,
                        playerYaw, canvasOk, ox, oy, dsx, dsy, clip, true);
                if (!occupied) free++;
            }
            sb.append("sail_hook_free=").append(free).append("\n");
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid sailing read error: {}", t.getMessage());
        }
    }

    private String safeStr(java.lang.reflect.Method m, Object target)
    {
        try
        {
            if (m == null) return "";
            Object v = m.invoke(target);
            return v == null ? "" : v.toString();
        }
        catch (Throwable t) { return ""; }
    }

    private WorldPoint objWorld(Object o)
    {
        try { return o instanceof TileObject ? ((TileObject) o).getWorldLocation() : null; }
        catch (Throwable t) { return null; }
    }

    private void emitSailFacility(StringBuilder sb, String prefix,
                                  java.lang.reflect.Method getter, Object boat,
                                  WorldView wv, WorldPoint playerLoc, int playerYaw,
                                  boolean canvasOk, int ox, int oy,
                                  double dsx, double dsy, Rectangle clip)
    {
        Object o = null;
        try { if (getter != null) o = getter.invoke(boat); } catch (Throwable ignored) { }
        if (o == null)
        {
            sb.append(prefix).append("_present=false\n");
            sb.append(prefix).append("_state=not_found\n");
            appendBox(sb, prefix + "_", null);
            return;
        }
        sb.append(prefix).append("_present=true\n");
        emitSailObject(sb, prefix + "_", o, wv, playerLoc, playerYaw,
                canvasOk, ox, oy, dsx, dsy, clip, false);
    }

    // Emits one boat facility. Returns whether it is occupied, which is only
    // computed when wantOccupancy is set.
    private boolean emitSailObject(StringBuilder sb, String k, Object o,
                                   WorldView wv, WorldPoint playerLoc, int playerYaw,
                                   boolean canvasOk, int ox, int oy,
                                   double dsx, double dsy, Rectangle clip,
                                   boolean wantOccupancy)
    {
        boolean occupied = false;
        try
        {
            if (!(o instanceof TileObject)) { sb.append(k).append("state=error\n"); return false; }
            TileObject to = (TileObject) o;
            WorldPoint w = to.getWorldLocation();

            String state = "offscreen";
            int[]  box   = null;
            Shape shape = null;
            try { shape = to.getClickbox(); } catch (Throwable ignored) { }
            if (shape == null && to instanceof GameObject)
                try { shape = ((GameObject) to).getConvexHull(); } catch (Throwable ignored) { }
            box = shapeBox(shape, canvasOk, ox, oy, dsx, dsy, clip);
            if (box != null) state = "ok";
            else if (w != null)
            {
                Object[] rt = resolveTile(wv, w.getX(), w.getY(), w.getPlane(),
                        canvasOk, ox, oy, dsx, dsy, clip);
                box   = (int[]) rt[1];
                state = box != null ? "ok_tile" : (String) rt[0];
            }

            Object[] bear = (playerLoc != null && w != null)
                    ? bearingTo(playerLoc, w.getX(), w.getY(), playerYaw)
                    : new Object[]{ -1, -1, -999, "UNKNOWN" };

            sb.append(k).append("id=").append(to.getId()).append("\n");
            sb.append(k).append("world_x=").append(w == null ? -1 : w.getX()).append("\n");
            sb.append(k).append("world_y=").append(w == null ? -1 : w.getY()).append("\n");
            sb.append(k).append("plane=").append(w == null ? -1 : w.getPlane()).append("\n");
            sb.append(k).append("dist_tiles=").append(bear[0]).append("\n");
            sb.append(k).append("state=").append(state).append("\n");
            sb.append(k).append("visible=").append(box != null).append("\n");
            appendBox(sb, k, box);
            sb.append(k).append("direction=").append(bear[3]).append("\n");

            if (wantOccupancy && w != null)
            {
                // Nearest actor to the facility. Proximity, not a true
                // "is manning it" flag, which the client does not expose.
                String  who     = "";
                boolean isSelf  = false;
                int     bestD   = Integer.MAX_VALUE;
                try
                {
                    if (client.getLocalPlayer() != null)
                    {
                        WorldPoint me = client.getLocalPlayer().getWorldLocation();
                        if (me != null)
                        {
                            int d = chebyshev(me, w);
                            if (d <= 1) { bestD = d; who = "you"; isSelf = true; }
                        }
                    }
                    if (wv != null)
                        for (net.runelite.api.Player p : wv.players())
                        {
                            if (p == null || p == client.getLocalPlayer()) continue;
                            WorldPoint pw = p.getWorldLocation();
                            if (pw == null) continue;
                            int d = chebyshev(pw, w);
                            if (d > 1 || d >= bestD) continue;
                            bestD  = d;
                            who    = p.getName() == null ? "player" : p.getName();
                            isSelf = false;
                        }
                    if (wv != null)
                        for (NPC n : wv.npcs())
                        {
                            if (n == null) continue;
                            WorldPoint nw = n.getWorldLocation();
                            if (nw == null) continue;
                            int d = chebyshev(nw, w);
                            if (d > 1 || d >= bestD) continue;
                            bestD  = d;
                            who    = n.getName() == null ? "npc" : n.getName();
                            isSelf = false;
                        }
                }
                catch (Throwable ignored) { }

                occupied = bestD != Integer.MAX_VALUE;
                sb.append(k).append("occupied=").append(occupied).append("\n");
                sb.append(k).append("occupant=").append(who).append("\n");
                sb.append(k).append("occupant_is_you=").append(isSelf).append("\n");
                sb.append(k).append("occupant_dist=")
                  .append(occupied ? bestD : -1).append("\n");
            }
        }
        catch (Throwable ignored) { sb.append(k).append("state=error\n"); }
        return occupied;
    }

    // -----------------------------------------------------------------------
    // Bank quantities for a watch list (V2.48). Whole-bank export would be
    // far too large, so only the configured items are reported.
    // -----------------------------------------------------------------------
    private void parseBankList(String spec)
    {
        if (spec == null) spec = "";
        if (spec.equals(bankSpecRaw)) return;
        bankSpecRaw = spec;
        bankNames.clear();
        bankMatch.clear();
        bankIds.clear();

        for (String tok : spec.split("[,;\r\n]+"))
        {
            tok = tok.trim();
            if (tok.isEmpty()) continue;
            try
            {
                String label, value;
                int eq = tok.indexOf('=');
                if (eq > 0) { label = tok.substring(0, eq).trim(); value = tok.substring(eq + 1).trim(); }
                else        { label = tok;                          value = tok; }

                String key = sanitiseKey(label);
                if (key.isEmpty() || bankNames.contains(key)) continue;

                bankNames.add(key);
                if (value.matches("\\d+")) { bankIds.add(Integer.parseInt(value)); bankMatch.add(""); }
                else                       { bankIds.add(-1); bankMatch.add(value.toLowerCase()); }
            }
            catch (Exception ignored) { }
            if (bankNames.size() >= 24) break;
        }
        log.info("GEVisualAid v2.48 watching {} bank item(s): {}", bankNames.size(), bankNames);
    }

    private void appendBank(StringBuilder sb)
    {
        try { parseBankList(config.bankWatchList()); } catch (Throwable ignored) { }

        // The client keeps the bank container populated after it has been
        // opened once, so counts stay readable away from a bank.
        ItemContainer bank = null;
        try { bank = client.getItemContainer(InventoryID.BANK); } catch (Throwable ignored) { }

        boolean open = false;
        try
        {
            Widget w = client.getWidget(12, 0);
            open = w != null && !w.isHidden();
        }
        catch (Throwable ignored) { }

        sb.append("bank_available=").append(bank != null).append("\n");
        sb.append("bank_open=").append(open).append("\n");
        sb.append("bank_stale=").append(bank != null && !open).append("\n");
        sb.append("bank_watch_count=").append(bankNames.size()).append("\n");
        if (bank == null || bankNames.isEmpty()) return;

        int[]     qty = new int[bankNames.size()];
        boolean[] ph  = new boolean[bankNames.size()];   // 2.64

        // 2.64 - resolve each id-based entry to its NAME once. A placeholder
        // has a DIFFERENT id from the real item, so an id-matched entry can
        // never recognise its own placeholder by id - only by the name the
        // placeholder carries. Done here rather than in the item loop so it
        // is one lookup per watch entry, not one per bank slot.
        String[] want = new String[bankNames.size()];
        for (int i = 0; i < bankNames.size(); i++)
        {
            want[i] = bankIds.get(i) >= 0
                    ? safeItemName(bankIds.get(i)).toLowerCase()
                    : bankMatch.get(i);
        }

        try
        {
            for (Item it : bank.getItems())
            {
                if (it == null || it.getId() <= 0 || it.getQuantity() <= 0) continue;
                // 2.63 - an emptied bank slot keeps a PLACEHOLDER: a
                // distinct item id carrying the real item name, which the
                // exact-name match below happily counted as 1. That made
                // an empty bank indistinguishable from one item left.
                // 2.64 - they are still not counted, but they are no longer
                // thrown away: a placeholder is POSITIVE EVIDENCE that this
                // watch entry names a real item, because the placeholder
                // carries that item's own name. See bank_<name>_placeholder.
                boolean placeholder = isBankPlaceholder(it.getId());
                String nm = null;
                for (int i = 0; i < bankNames.size(); i++)
                {
                    if (!placeholder && bankIds.get(i) >= 0)
                    {
                        if (bankIds.get(i) == it.getId()) qty[i] += it.getQuantity();
                        continue;
                    }
                    if (nm == null) nm = safeItemName(it.getId()).toLowerCase();
                    // Exact name match, so "Logs" does not also collect
                    // "Oak logs" and "Yew logs".
                    if (!nm.equals(want[i])) continue;
                    if (placeholder) ph[i] = true;
                    else             qty[i] += it.getQuantity();
                }
            }
        }
        catch (Throwable t) { log.warn("GEVisualAid bank read error: {}", t.getMessage()); }

        StringBuilder names = new StringBuilder();
        for (int i = 0; i < bankNames.size(); i++)
        {
            if (names.length() > 0) names.append(",");
            names.append(bankNames.get(i));
            sb.append("bank_").append(bankNames.get(i)).append("=").append(qty[i]).append("\n");
            // 2.64 - "this name matches a real item, and the bank has a slot
            // reserved for it". A consumer seeing 0 alongside placeholder=true
            // knows the count is an EMPTY BANK and not a mistyped watch entry.
            // Those two are otherwise identical readings, and telling them
            // apart previously cost a wasted withdraw click.
            sb.append("bank_").append(bankNames.get(i)).append("_placeholder=").append(ph[i]).append("\n");
        }
        sb.append("bank_watch_names=").append(names).append("\n");
    }

    // -----------------------------------------------------------------------
    // Incoming attack style (V2.48).
    //
    // The client does not label attack styles, so this is inference, and it
    // is reported as such. A projectile aimed at the player means ranged or
    // magic; an attacker adjacent with no projectile means melee.
    // -----------------------------------------------------------------------
    // 2.129 — an NPC's own action list, which is the only table-free way to
    // tell a thing that can hit you from a thing you can talk to. Uses the
    // TRANSFORMED composition first: an NPC that changes form (and several
    // slayer monsters do) carries its real actions there.
    private NPCComposition npcComp(NPC n)
    {
        try
        {
            NPCComposition c = n.getTransformedComposition();
            return c != null ? c : n.getComposition();
        }
        catch (Throwable t) { return null; }
    }

    // "Attack" in the action list. Not a name, not an id, not a combat level
    // — the action is what the CLIENT itself offers on right-click, so it is
    // right for a monster nobody has catalogued and it goes false the moment
    // the NPC stops being attackable.
    private boolean npcIsAttackable(NPC n)
    {
        try
        {
            NPCComposition c = npcComp(n);
            if (c == null) return false;
            String[] a = c.getActions();
            if (a == null) return false;
            for (String s : a)
                if (s != null && s.equalsIgnoreCase("Attack")) return true;
            return false;
        }
        catch (Throwable t) { return false; }
    }

    // The whole list, published so the reading above is checkable against
    // what the client actually offers without a deploy. Separators stripped
    // for the same reason portfolio_items strips them.
    private String npcActionList(NPC n)
    {
        try
        {
            NPCComposition c = npcComp(n);
            if (c == null) return "";
            String[] a = c.getActions();
            if (a == null) return "";
            StringBuilder out = new StringBuilder();
            for (String s : a)
            {
                if (s == null || s.isEmpty() || "null".equals(s)) continue;
                if (out.length() > 0) out.append('/');
                out.append(s.replace('/', ' ').replace(',', ' ')
                            .replace('=', ' ').replace('\n', ' '));
            }
            return out.toString();
        }
        catch (Throwable t) { return ""; }
    }

    private int npcCombatLevel(NPC n)
    {
        try
        {
            NPCComposition c = npcComp(n);
            return c == null ? -1 : c.getCombatLevel();
        }
        catch (Throwable t) { return -1; }
    }

    // Published raw and never interpreted. An attack animation would answer
    // "is it swinging at me right now", but knowing WHICH animation means an
    // attack needs a per-monster table, which this repo does not keep. So the
    // number goes out for observation and nothing acts on it.
    private int safeNpcAnim(NPC n)
    {
        try { return n.getAnimation(); }
        catch (Throwable t) { return -1; }
    }

    private void appendAttackStyle(StringBuilder sb)
    {
        long now = System.currentTimeMillis();
        long since = attLastProjectileMs == 0 ? -1 : (now - attLastProjectileMs);

        sb.append("att_projectile_id=").append(attLastProjectile).append("\n");
        sb.append("att_projectile_age_ms=").append(since).append("\n");
        sb.append("att_projectile_count=").append(attProjectileCount).append("\n");
        sb.append("att_projectile_cycles_left=").append(attLastProjectileCycles).append("\n");

        // Who is attacking us, and how close.
        String  byName = "", byActions = "";
        int     byId   = -1, byDist = -1, byLevel = -1;
        boolean melee  = false, byAttackable = false;
        try
        {
            WorldPoint me = client.getLocalPlayer() == null
                    ? null : client.getLocalPlayer().getWorldLocation();
            WorldView wv = client.getTopLevelWorldView();
            if (me != null && wv != null)
            {
                for (NPC n : wv.npcs())
                {
                    if (n == null) continue;
                    if (n.getInteracting() != client.getLocalPlayer()) continue;
                    WorldPoint w = n.getWorldLocation();
                    if (w == null) continue;
                    int d = chebyshev(me, w);
                    boolean atk = npcIsAttackable(n);
                    // AN ATTACKABLE NPC WINS OVER A NEARER HARMLESS ONE.
                    // 2.129: a shopkeeper standing on top of you while a
                    // hellhound bites from two tiles away must not be the one
                    // reported - nearest alone picks the shopkeeper and the
                    // melee reading then depends on who happens to be closer.
                    if (byDist >= 0)
                    {
                        if (byAttackable && !atk) continue;
                        if (byAttackable == atk && d >= byDist) continue;
                    }
                    byDist = d;
                    byId   = safeNpcId(n);
                    byName = n.getName() == null ? "" : n.getName();
                    byAttackable = atk;
                    byActions = npcActionList(n);
                    byLevel   = npcCombatLevel(n);
                }
                // Adjacent, or within reach of a halberd-length attacker -
                // AND something we could attack back.
                //
                // 2.129: `getInteracting() == me` means the NPC is FACING us,
                // which a shopkeeper does while you talk to it. Josh, live:
                // "it also just triggered when i was standing next to an non
                // aggressive npc. talking to a npc. it only should fire when
                // im actively being attacked." Until 2.129 this published
                // att_style=MELEE for every conversation.
                //
                // THE ACTION LIST IS THE DISCRIMINATOR, AND IT IS PRE-DAMAGE.
                // A hitsplat would also prove an attack and was rejected for
                // Josh's reason: "a hitsplat means its not protected me from
                // it" - by then the hit has landed, which is the one thing a
                // prayer switcher exists to prevent. An NPC's own actions say
                // what it is BEFORE it swings, they are self-describing, and
                // they self-correct the way #Take on the bar dispenser does.
                melee = byDist >= 0 && byDist <= 2 && byAttackable;

                // 2.129 — and the whole neighbourhood, for /attack. Same
                // loop cost as the scan above; it is the same npcs() walk.
                StringBuilder near = new StringBuilder(512);
                int shown = 0, seen = 0;
                for (NPC n : wv.npcs())
                {
                    if (n == null) continue;
                    WorldPoint w = n.getWorldLocation();
                    if (w == null) continue;
                    int d = chebyshev(me, w);
                    if (d > ATT_NEAR_TILES) continue;
                    seen++;
                    if (shown >= ATT_NEAR_MAX) continue;
                    boolean facing = n.getInteracting() == client.getLocalPlayer();
                    near.append("att_near_").append(shown).append('=')
                        .append(sanitiseValue(n.getName() == null ? "" : n.getName()))
                        .append(",id=").append(safeNpcId(n))
                        .append(",dist=").append(d)
                        .append(",facing_me=").append(facing)
                        .append(",attackable=").append(npcIsAttackable(n))
                        .append(",level=").append(npcCombatLevel(n))
                        .append(",anim=").append(safeNpcAnim(n));
                    // 2.129 - the catalogued style and max hit per NPC, so
                    // /attack answers "what is it attacking me with" for
                    // everything on screen and not just the current attacker.
                    boolean nd = false;
                    try { nd = config.npcStyleDataEnabled(); } catch (Throwable ignored3) { }
                    if (nd)
                    {
                        int nid = safeNpcId(n);
                        near.append(",styles=")
                            .append(nid >= 0 ? NpcStyleData.styleNames(nid) : "")
                            .append(",max_hit=")
                            .append(nid >= 0 ? NpcStyleData.maxHit(nid) : -1)
                            .append(",aggro=")
                            .append(nid >= 0 ? NpcStyleData.aggressive(nid) : -1);
                    }
                    near.append(",actions=").append(sanitiseValue(npcActionList(n)))
                        .append('\n');
                    shown++;
                }
                near.append("att_near_count=").append(shown).append("\n");
                near.append("att_near_seen=").append(seen).append("\n");
                near.append("att_near_radius=").append(ATT_NEAR_TILES).append("\n");
                near.append("att_near_cap=").append(ATT_NEAR_MAX).append("\n");
                near.append("att_nearby_state=")
                    .append(seen == 0 ? "nothing_within_radius" : "ok").append("\n");
                attNearbyBlock = near.toString();

                // 2.131 - the attack log, newest FIRST. Built here on the
                // client thread for the same reason everything else is.
                StringBuilder sq = new StringBuilder(1024);
                for (int i = 0; i < attSeenCount; i++)
                {
                    int ix = (attSeenPos - 1 - i + 2 * ATT_SEEN_MAX) % ATT_SEEN_MAX;
                    if (attSeen[ix] == null) continue;
                    sq.append("att_seen_").append(i).append('=')
                      .append(attSeen[ix]).append('\n');
                }
                sq.append("att_seen_count=").append(attSeenCount).append("\n");
                sq.append("att_seen_cap=").append(ATT_SEEN_MAX).append("\n");
                // 2.135 - how the pairing is actually going. Three numbers
                // that were invisible while a whole Zulrah trip recorded
                // zero projectiles: paired, unplaceable, and ambiguous.
                sq.append("att_proj_paired=").append(attProjPaired).append("\n");
                sq.append("att_proj_unsourced=").append(attProjUnsourced).append("\n");
                sq.append("att_proj_ambiguous=").append(attProjAmbiguous).append("\n");
                // Non-zero means a projectile resolved to a boss that is not
                // the one that fired it: a re-skin, or a shared id. Either
                // way the STYLE behind that id may not be this monster's.
                sq.append("att_proj_boss_mismatch=")
                  .append(attProjBossMismatch).append("\n");
                sq.append("att_seen_state=")
                  .append(attSeenCount == 0 ? "nothing_has_attacked_yet" : "ok")
                  .append("\n");
                attSeenBlock = sq.toString();

                // 2.132 - the cumulative catalogue, and its periodic flush.
                // Both here because this is the client thread and this block
                // only runs when the attack-style box is on.
                // 2.133 - the source goes in HERE, once a tick, not once per
                // animation: attLogFile() reads config and calls mkdirs, which
                // has no business running on every swing. The recorder then
                // only has to call ensureLoaded().
                if (attLogOn())
                {
                    NpcAttackLog.setSource(attLogFile());
                    NpcAttackLog.ensureLoaded();
                }
                attLogBlock = attLogOn()
                        ? NpcAttackLog.block(ATT_LOG_SHOW)
                        : "att_log_state=off - tick \"NPC attack catalogue\"\n";
                attLogFlush(false);
                try { attNearbyTick = client.getTickCount(); }
                catch (Throwable ignored2) { }
            }
        }
        catch (Throwable ignored) { }

        // 2.129 — the NPC's own catalogued style, when the setting is on, the
        // attacker is attackable, and the table lists EXACTLY ONE style.
        //
        // Josh: "cant it just show npcs attacking me with mage, range or
        // melee? we have the bosses attacks covered". This is that half.
        // soleStyle returns null for all 732 hybrid rows, so a Tormented
        // Demon is never answered from here - the projectile decides those.
        String npcStyle = null;
        boolean npcData = false;
        try { npcData = config.npcStyleDataEnabled(); } catch (Throwable ignored) { }
        if (npcData && byAttackable && byId >= 0)
            npcStyle = NpcStyleData.soleStyle(byId);

        // 2.129 — the evidence for the melee reading, published beside it so
        // it can be checked against the right-click menu without a deploy.
        // att_attacker_attackable=false with a name beside it is exactly the
        // conversation case, and now it says so. The table's own reading goes
        // out whether or not it was used, so "it did not pray" can be told
        // from "the table had nothing to say".
        sb.append("att_npc_data_enabled=").append(npcData).append("\n");
        if (npcData)
        {
            sb.append("att_npc_data_state=").append(NpcStyleData.state()).append("\n");
            sb.append("att_npc_data_rows=").append(NpcStyleData.rows()).append("\n");
            sb.append("att_attacker_styles=")
              .append(byId >= 0 ? NpcStyleData.styleNames(byId) : "").append("\n");
            sb.append("att_attacker_style_mask=")
              .append(byId >= 0 ? NpcStyleData.styleMask(byId) : 0).append("\n");
            sb.append("att_attacker_max_hit=")
              .append(byId >= 0 ? NpcStyleData.maxHit(byId) : -1).append("\n");
            sb.append("att_attacker_aggressive=")
              .append(byId >= 0 ? NpcStyleData.aggressive(byId) : -1).append("\n");
            sb.append("att_attacker_sole_style=")
              .append(npcStyle == null ? "" : npcStyle).append("\n");
            sb.append("att_attacker_sole_overhead=")
              .append(npcStyle == null ? "" : NpcStyleData.overheadFor(npcStyle)).append("\n");
        }
        sb.append("att_attacker_attackable=").append(byAttackable).append("\n");
        sb.append("att_attacker_actions=").append(sanitiseValue(byActions)).append("\n");
        sb.append("att_attacker_combat_level=").append(byLevel).append("\n");
        sb.append("att_attacker_name=").append(byName).append("\n");
        sb.append("att_attacker_id=").append(byId).append("\n");
        sb.append("att_attacker_dist=").append(byDist).append("\n");
        sb.append("att_under_attack=").append(byDist >= 0).append("\n");
        // 2.130 - the hold, published so the flap fix is observable and the
        // 4000ms stays checkable against a real attack interval.
        sb.append("att_projectile_hold_ms=").append(ATT_PROJ_HOLD_MS).append("\n");
        sb.append("att_projectile_hold_style=").append(attProjHoldStyle).append("\n");
        sb.append("att_projectile_hold_age_ms=")
          .append(attProjHoldMs == 0 ? -1 : (now - attProjHoldMs)).append("\n");
        sb.append("att_projectile_hold_attacker=").append(attProjHoldId).append("\n");

        // "In flight now" - within roughly two ticks.
        //
        // THE COMMENT THAT USED TO BE HERE SAID THE BUG OUT LOUD: "so a
        // projectile from the previous attack does not linger as the current
        // style". Not lingering is right for a projectile in FLIGHT and wrong
        // for what the monster is DOING - between two mage attacks it left
        // adjacency as the only evidence, and adjacency can only say MELEE.
        boolean recentProj = since >= 0 && since <= ATT_PROJ_MS;

        // 2.130 - THE HOLD. A style we have actually SEEN this attacker use
        // outranks adjacency until it lapses, so the gap between attacks no
        // longer reads as melee. Narrowed through the table here because the
        // hold has to remember MAGIC or RANGED, not "one of the two".
        String liveNarrow = recentProj && attLastProjectile >= 0
                ? ProjectileStyles.styleOf(attLastProjectile) : "";
        if (!liveNarrow.isEmpty() && !ProjectileStyles.UNKNOWN.equals(liveNarrow)
                && byId >= 0)
        {
            attProjHoldMs    = now;
            attProjHoldId    = byId;      // TIED TO THE ATTACKER, see below
            attProjHoldStyle = liveNarrow;
        }
        // IT IS TIED TO THE ATTACKER ID ON PURPOSE. A gorilla dying and a
        // melee monster taking over must not inherit the gorilla's magic
        // hold - that would pray magic at something punching you, which is
        // worse than the flap this fixes.
        boolean projHeld = byId >= 0 && byId == attProjHoldId
                && attProjHoldMs > 0
                && (now - attProjHoldMs) <= ATT_PROJ_HOLD_MS
                && !attProjHoldStyle.isEmpty();

        // 2.129 CHANGED WHAT MELEE MEANS, SO att_basis SAYS SO. It used to be
        // adjacent_no_projectile and it now also requires the NPC to offer
        // "Attack". The basis string is the field a consumer reads to know
        // WHY, so changing the rule without changing the word would leave
        // every reader believing the old one - the `queued` / `flight_lost`
        // lesson. A talking NPC now lands on the `facing_but_not_attackable`
        // branch, which is a NONE, not a MELEE.
        // THE ORDER BELOW IS THE DESIGN. npc_data ranks BELOW a live
        // projectile and ABOVE adjacency, because a projectile is the
        // narrowest and most current evidence and the only thing that can
        // answer a style SWITCHER - while adjacency only ever yields MELEE,
        // so a ranged-only monster standing next to you reads MELEE from
        // distance alone and the table is strictly better than that.
        String style, conf;
        if (recentProj)          { style = "RANGED_OR_MAGIC"; conf = "projectile"; }
        // 2.130 - a style this attacker was SEEN using, still inside the hold.
        // Above npc_data because it is an observation of this fight rather
        // than a catalogue entry, and above adjacency for the reason the hold
        // exists at all.
        else if (projHeld)       { style = attProjHoldStyle;
                                   conf = "projectile_held"; }
        else if (npcStyle != null && byDist >= 0)
                                 { style = npcStyle;
                                   conf = "npc_data_sole_style"; }
        else if (melee)          { style = "MELEE";
                                   conf = "adjacent_attackable_no_projectile"; }
        else if (byDist >= 0 && !byAttackable)
                                 { style = "NONE";
                                   conf = "facing_but_not_attackable"; }
        else if (byDist >= 0)    { style = "UNKNOWN";         conf = "attacker_out_of_melee_range"; }
        else                     { style = "NONE";            conf = "no_attacker"; }

        // 2.129 - the same readings, cached for /attack. Built here because
        // this is the client thread; the handler must not re-derive them.
        attSummaryBlock = "att_summary_state=ok\n"
                + "att_style=" + style + "\n"
                + "att_basis=" + conf + "\n"
                + "att_overhead=" + NpcStyleData.overheadFor(style) + "\n"
                + "att_npc_data_enabled=" + npcData + "\n"
                + (npcData ? "att_npc_data_state=" + NpcStyleData.state() + "\n"
                           + "att_npc_data_rows=" + NpcStyleData.rows() + "\n"
                           + "att_attacker_styles="
                           + (byId >= 0 ? NpcStyleData.styleNames(byId) : "") + "\n"
                           + "att_attacker_max_hit="
                           + (byId >= 0 ? NpcStyleData.maxHit(byId) : -1) + "\n"
                         : "")
                + "att_attacker_name=" + sanitiseValue(byName) + "\n"
                + "att_attacker_dist=" + byDist + "\n"
                + "att_attacker_attackable=" + byAttackable + "\n"
                + "att_attacker_actions=" + sanitiseValue(byActions) + "\n"
                + "att_attacker_combat_level=" + byLevel + "\n"
                + "att_projectile_id=" + attLastProjectile + "\n"
                + "att_projectile_age_ms=" + since + "\n";

        // 2.129 — ONE FIELD THE CONSUMER CAN ACT ON, whatever decided it.
        // Before this, a consumer had to re-derive the overhead from the style
        // in its own code for melee and read att_projectile_overhead for a
        // projectile - two spellings of one mapping, in two languages. "" for
        // NONE, UNKNOWN and RANGED_OR_MAGIC, which all mean "pray nothing".
        sb.append("att_overhead=").append(NpcStyleData.overheadFor(style)).append("\n");
        sb.append("att_style=").append(style).append("\n");
        sb.append("att_basis=").append(conf).append("\n");

        // -------------------------------------------------------------------
        // 2.128 — RANGED vs MAGIC, which att_style above cannot answer.
        //
        // att_style IS DELIBERATELY UNCHANGED. It has published
        // RANGED_OR_MAGIC since 2.126 and the skiller reads it; narrowing it
        // in place would change what an existing reader is being told without
        // that reader being touched, which is the `queued` / `flight_lost`
        // lesson. The new answer arrives as a NEW field, and a consumer that
        // wants it asks for it.
        //
        // AND IT NAMES WHICH KIND OF NOTHING IT IS, because a blank style and
        // a style nobody could work out need opposite repairs:
        //   no_projectile  — none has ever been aimed at us this session
        //   stale          — one was, but too long ago to be this attack
        //   table:<boss>   — matched, and here is the boss it belongs to
        //   not_in_table   — a real, current projectile this table does not
        //                    know. The gap is bosses-only coverage, and a
        //                    consumer must pray NOTHING on it.
        // -------------------------------------------------------------------
        String projStyle, projSource, projBoss = "";
        if (attLastProjectile < 0)
        {
            projStyle  = "NONE";
            projSource = "no_projectile";
        }
        else if (!recentProj)
        {
            projStyle  = "NONE";
            projSource = "stale";
        }
        else
        {
            projStyle = ProjectileStyles.styleOf(attLastProjectile);
            projBoss  = ProjectileStyles.bossOf(attLastProjectile);
            projSource = ProjectileStyles.UNKNOWN.equals(projStyle)
                    ? "not_in_table" : ("table:" + projBoss);
        }

        sb.append("att_projectile_style=").append(projStyle).append("\n");
        sb.append("att_projectile_style_source=").append(projSource).append("\n");
        sb.append("att_projectile_boss=").append(projBoss).append("\n");
        // The prayer to turn on, spelled as the Prayer enum spells it, so a
        // consumer compares it with pray_overhead instead of re-deriving the
        // mapping. "" on NONE and on UNKNOWN — there is nothing to pray.
        sb.append("att_projectile_overhead=")
          .append(ProjectileStyles.overheadFor(projStyle)).append("\n");
        // Which table this VM has. A machine running an older plugin is the
        // failure that looks most like a working one, and 2.99 established
        // the fleet can genuinely differ.
        sb.append("att_projectile_table_size=")
          .append(ProjectileStyles.size()).append("\n");
    }

    // -----------------------------------------------------------------------
    // Active prayers (V2.48). Straight from isPrayerActive over the Prayer
    // enum, so no varbit table is needed here.
    // -----------------------------------------------------------------------
    private void appendPrayers(StringBuilder sb)
    {
        StringBuilder on = new StringBuilder();
        int count = 0;
        String overhead = "";
        try
        {
            for (Prayer p : Prayer.values())
            {
                boolean active;
                try { active = client.isPrayerActive(p); } catch (Throwable t) { continue; }
                if (!active) continue;
                count++;
                String nm = p.name();
                if (on.length() > 0) on.append(",");
                on.append(nm);
                if (nm.startsWith("PROTECT_FROM_") || nm.equals("RETRIBUTION")
                        || nm.equals("REDEMPTION") || nm.equals("SMITE"))
                    overhead = nm;
            }
        }
        catch (Throwable ignored) { }

        sb.append("pray_active_count=").append(count).append("\n");
        sb.append("pray_active=").append(on).append("\n");
        sb.append("pray_overhead=").append(overhead).append("\n");

        int quick = -1;
        try { quick = client.getVarbitValue(4102); } catch (Throwable ignored) { }
        sb.append("pray_quick_active=").append(quick == 1).append("\n");
    }

    // -----------------------------------------------------------------------
    // Rune counting and remaining casts (V2.47).
    // -----------------------------------------------------------------------
    private void appendRunes(StringBuilder sb)
    {
        Map<String, Integer> counts = new HashMap<>();
        Map<String, Integer> pure   = new HashMap<>();
        Map<String, Boolean> inf    = new HashMap<>();

        try
        {
            // ---- inventory ----
            Map<Integer, Integer> inv = new HashMap<>();
            try
            {
                ItemContainer c = client.getItemContainer(InventoryID.INV);
                if (c != null)
                    for (Item it : c.getItems())
                        if (it != null && it.getId() > 0)
                            inv.merge(it.getId(), it.getQuantity(), Integer::sum);
            }
            catch (Throwable ignored) { }

            // ---- rune pouch ----
            // Type varbits hold a rune ENUM index, not an item id, so they are
            // resolved through the client's rune enum.
            int[][] pouch = {
                    { RP_TYPE_1, RP_QTY_1 }, { RP_TYPE_2, RP_QTY_2 }, { RP_TYPE_3, RP_QTY_3 }
            };
            int pouchTotal = 0;
            for (int[] slot : pouch)
            {
                try
                {
                    int typeIdx = client.getVarbitValue(slot[0]);
                    int qty     = client.getVarbitValue(slot[1]);
                    if (typeIdx <= 0 || qty <= 0) continue;
                    int itemId = runeIdFromPouchType(typeIdx);
                    if (itemId <= 0) continue;
                    inv.merge(itemId, qty, Integer::sum);
                    pouchTotal += qty;
                }
                catch (Throwable ignored) { }
            }
            sb.append("rune_pouch_total=").append(pouchTotal).append("\n");

            // ---- tally plain runes ----
            for (String[] r : RUNE_TYPES)
            {
                int id = Integer.parseInt(r[1]);
                int n  = inv.getOrDefault(id, 0);
                counts.merge(r[0], n, Integer::sum);
                pure.merge(r[0], n, Integer::sum);
            }

            // ---- combination runes credit BOTH elements ----
            StringBuilder combos = new StringBuilder();
            for (String[] c : RUNE_COMBOS)
            {
                int n = inv.getOrDefault(Integer.parseInt(c[0]), 0);
                if (n <= 0) continue;
                counts.merge(c[2], n, Integer::sum);
                counts.merge(c[3], n, Integer::sum);
                if (combos.length() > 0) combos.append(",");
                combos.append(c[1]).append(":").append(n);
            }
            sb.append("rune_combination=").append(combos).append("\n");

            // ---- equipped staff granting unlimited runes ----
            String infFrom = "";
            try
            {
                ItemContainer eq = client.getItemContainer(InventoryID.WORN);
                if (eq != null)
                    for (Item it : eq.getItems())
                    {
                        if (it == null || it.getId() <= 0) continue;
                        String nm = safeItemName(it.getId()).toLowerCase();
                        if (nm.isEmpty()) continue;

                        // 2.115: THE KODAI WAND IS NEITHER A STAFF NOR A TOME.
                        // The test was `staff || tome`, so a Kodai was skipped
                        // entirely and water counted as ZERO - which with rune
                        // tracking on means rune_cast_remaining=0 and an
                        // instant false "out of runes". Josh, 2026-10-19:
                        // "when I have a Kodai wand equipped it gives me
                        // unlimited water runes, so I don't have them in my
                        // inventory".
                        //
                        // THE NAME IS NOT A RELIABLE SIGNAL AND THERE IS NO
                        // BETTER ONE. The cache has no param for it - checked
                        // ParamID in runelite-api 1.13.2, nothing about runes -
                        // and the only other place the game states it is the
                        // spellbook's rune row, which exists solely while the
                        // magic tab is open. So this stays a heuristic, and
                        // the two things that make a heuristic acceptable are
                        // done instead: it SAYS what it concluded
                        // (rune_infinite / rune_infinite_from), and the
                        // operator can override it (runeInfiniteExtra) without
                        // waiting for a release.
                        boolean supplies = nm.contains("staff") || nm.contains("tome")
                                        || nm.contains("wand")  || nm.contains("sceptre");
                        if (!supplies) continue;
                        infFrom = safeItemName(it.getId());
                        // A NAMED EXCEPTION, not a table of every staff: these
                        // supply an element their NAME does not contain, so
                        // the element match below cannot find them. Anything
                        // whose name does carry its element needs no entry.
                        if (nm.contains("kodai")) inf.put("water", Boolean.TRUE);
                        for (String el : new String[]{ "air", "water", "earth", "fire" })
                            if (nm.contains(el)) inf.put(el, Boolean.TRUE);
                        // Combination staves cover two elements each.
                        if (nm.contains("mist"))  { inf.put("air",   true); inf.put("water", true); }
                        if (nm.contains("dust"))  { inf.put("air",   true); inf.put("earth", true); }
                        if (nm.contains("mud"))   { inf.put("water", true); inf.put("earth", true); }
                        if (nm.contains("smoke")) { inf.put("air",   true); inf.put("fire",  true); }
                        if (nm.contains("steam")) { inf.put("water", true); inf.put("fire",  true); }
                        if (nm.contains("lava"))  { inf.put("earth", true); inf.put("fire",  true); }
                    }
            }
            catch (Throwable ignored) { }

            // THE OPERATOR OVERRIDE, applied last so it always wins. The
            // heuristic above reads a NAME, and names are the thing this
            // repo has been bitten by most - so the escape hatch is a
            // setting rather than a release. Comma separated elements:
            // "water" for a Kodai the heuristic somehow missed.
            try
            {
                String extra = config.runeInfiniteExtra();
                if (extra != null)
                    for (String el : extra.split("[,;\\s]+"))
                    {
                        String e2 = el.trim().toLowerCase();
                        if (!e2.isEmpty()) { inf.put(e2, Boolean.TRUE); infFrom = infFrom.isEmpty() ? "setting" : (infFrom + " + setting"); }
                    }
            }
            catch (Throwable ignored) { }

            // WHAT IT CONCLUDED, AND FROM WHAT. Without this an unlimited
            // rune and a rune you simply have a lot of are the same number,
            // and a heuristic that guessed wrong is invisible.
            StringBuilder infList = new StringBuilder();
            for (java.util.Map.Entry<String, Boolean> e : inf.entrySet())
                if (Boolean.TRUE.equals(e.getValue()))
                { if (infList.length() > 0) infList.append(","); infList.append(e.getKey()); }
            sb.append("rune_infinite=").append(infList).append("\n");
            sb.append("rune_infinite_from=").append(infFrom.isEmpty() ? "none" : infFrom).append("\n");
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid rune count error: {}", t.getMessage());
        }

        // ---- emit ----
        StringBuilder held = new StringBuilder();
        for (String[] r : RUNE_TYPES)
        {
            String k = r[0];
            boolean unlimited = Boolean.TRUE.equals(inf.get(k));
            int n = unlimited ? 999999 : counts.getOrDefault(k, 0);
            if (n <= 0) continue;
            if (held.length() > 0) held.append(",");
            held.append(k);
            sb.append("rune_").append(k).append("=").append(n).append("\n");
            sb.append("rune_").append(k).append("_pure=")
              .append(pure.getOrDefault(k, 0)).append("\n");
            if (unlimited) sb.append("rune_").append(k).append("_unlimited=true\n");
        }
        sb.append("rune_held=").append(held).append("\n");

        // ---- remaining casts for the configured spell ----
        String spec = "";
        try { spec = config.castSpell(); } catch (Throwable ignored) { }
        if (spec == null) spec = "";
        spec = spec.trim();

        sb.append("rune_cast_spell=").append(spec).append("\n");
        if (spec.isEmpty()) { sb.append("rune_cast_remaining=-1\n"); return; }

        int    best    = Integer.MAX_VALUE;
        String limiter = "";
        try
        {
            for (String tok : spec.split("[,;]+"))
            {
                tok = tok.trim();
                if (tok.isEmpty()) continue;
                int c = tok.indexOf(':');
                if (c <= 0) continue;
                String type = tok.substring(0, c).trim().toLowerCase();
                int    need = Integer.parseInt(tok.substring(c + 1).trim());
                if (need <= 0) continue;

                int have = Boolean.TRUE.equals(inf.get(type))
                        ? 999999 : counts.getOrDefault(type, 0);
                int casts = have / need;
                if (casts < best) { best = casts; limiter = type; }
            }
        }
        catch (Throwable t) { best = Integer.MAX_VALUE; }

        sb.append("rune_cast_remaining=")
          .append(best == Integer.MAX_VALUE ? -1 : best).append("\n");
        sb.append("rune_cast_limiter=").append(limiter).append("\n");
    }

    // Rune pouch type varbits store an index into the game's rune enum
    // rather than an item id, so it has to be resolved.
    private int runeIdFromPouchType(int typeIdx)
    {
        try
        {
            EnumComposition e = client.getEnum(982);   // rune pouch rune enum
            if (e == null) return -1;
            return e.getIntValue(typeIdx);
        }
        catch (Throwable t) { return -1; }
    }

    // -----------------------------------------------------------------------
    // Motherlode Mine (2.86). See the notes beside the mlm* fields for why the
    // scene half is event driven and what each output field means. Everything
    // here runs on the CLIENT THREAD: the four subscribers, the seed walk and
    // the per-tick update are all client-thread callbacks, and the maps are
    // touched from nowhere else.
    // -----------------------------------------------------------------------
    @Subscribe
    public void onWallObjectSpawned(WallObjectSpawned event)
    {
        if (!mlmWasEnabled) return;
        try { mlmVeinSpawn(event.getWallObject(), false); } catch (Throwable ignored) { }
    }

    @Subscribe
    public void onWallObjectDespawned(WallObjectDespawned event)
    {
        if (!mlmWasEnabled) return;
        try { mlmVeinDespawn(event.getWallObject()); } catch (Throwable ignored) { }
    }

    @Subscribe
    public void onGameObjectSpawned(GameObjectSpawned event)
    {
        if (!mlmWasEnabled) return;
        try { mlmMachinerySpawn(event.getGameObject()); } catch (Throwable ignored) { }
    }

    @Subscribe
    public void onGameObjectDespawned(GameObjectDespawned event)
    {
        if (!mlmWasEnabled) return;
        try { mlmMachineryDespawn(event.getGameObject()); } catch (Throwable ignored) { }
    }

    // A world tile packed into one long, so the maps key on the THING rather
    // than on a list position. OSRS coordinates fit in 14 bits each.
    private static long mlmKey(int x, int y, int plane)
    {
        return ((long) (plane & 3) << 28) | ((long) (x & 0x3FFF) << 14) | (y & 0x3FFF);
    }
    private static int mlmKeyX(long k)     { return (int) ((k >>> 14) & 0x3FFF); }
    private static int mlmKeyY(long k)     { return (int) (k & 0x3FFF); }
    private static int mlmKeyPlane(long k) { return (int) ((k >>> 28) & 3); }

    // 1 = a vein that can be mined, 2 = the depleted object that replaces it,
    // 0 = not a motherlode vein at all.
    private static int mlmVeinState(int id)
    {
        if (id == ObjectID.MOTHERLODE_ORE_SINGLE
                || id == ObjectID.MOTHERLODE_ORE_LEFT
                || id == ObjectID.MOTHERLODE_ORE_MIDDLE
                || id == ObjectID.MOTHERLODE_ORE_RIGHT) return 1;
        if (id == ObjectID.MOTHERLODE_DEPLETED_SINGLE
                || id == ObjectID.MOTHERLODE_DEPLETED_LEFT
                || id == ObjectID.MOTHERLODE_DEPLETED_MIDDLE
                || id == ObjectID.MOTHERLODE_DEPLETED_RIGHT) return 2;
        return 0;
    }

    private int mlmTick()
    {
        try { return client.getTickCount(); } catch (Throwable ignored) { return -1; }
    }

    private void mlmVeinSpawn(WallObject o, boolean seeding)
    {
        if (o == null) return;
        int st = mlmVeinState(o.getId());
        if (st == 0) return;

        WorldPoint wp = o.getWorldLocation();
        if (wp == null) return;

        long  key = mlmKey(wp.getX(), wp.getY(), wp.getPlane());
        int   now = mlmTick();
        int[] cur = mlmVeins.get(key);

        if (cur == null)
        {
            mlmVeins.put(key, new int[]{ st, now, now, seeding ? 1 : 0 });
            return;
        }

        int prev = cur[0] < 0 ? -cur[0] : cur[0];
        if (prev != st)
        {
            // 2 -> 1 is a respawn, and the only transition this plugin can
            // time, because the depletion instant was witnessed on this same
            // tile. A SEEDED entry is skipped: its "since" is when the scene
            // was walked, not when the vein died, so sampling it would drag
            // the mean down for ever and the eta with it.
            boolean timed = prev == 2 && st == 1 && cur[3] == 0 && now >= 0 && cur[1] >= 0;
            // QUEUED, not reported. A scene rebuild produces a couple of
            // hundred of these in one tick and none of them is the mine
            // changing; the tick boundary is the only place that can tell.
            // Not while seeding either - the walk would name every vein in
            // the mine as a change.
            if (!seeding)
                mlmVeinPending.add(new long[]{ key, prev, st, timed ? (now - cur[1]) : -1 });
            cur[1] = now;
            cur[3] = 0;
        }
        cur[0] = st;
        cur[2] = now;
    }

    private void mlmVeinDespawn(WallObject o)
    {
        if (o == null) return;
        if (mlmVeinState(o.getId()) == 0) return;
        WorldPoint wp = o.getWorldLocation();
        if (wp == null) return;
        int[] cur = mlmVeins.get(mlmKey(wp.getX(), wp.getY(), wp.getPlane()));
        if (cur == null) return;
        if (cur[0] > 0) cur[0] = -cur[0];
        cur[2] = mlmTick();
    }

    // 1 strut ok, 2 strut broken, 3 wheel turning, 4 wheel stopped, 0 none of
    // them. ONE list, used by the spawn path and by the emit path, so the two
    // can never disagree about what a 26672 is - the fault that had
    // AG_Resolve accepting an obstacle CBT_ResolvePoint then called
    // unclickable, eleven times a run.
    static int mlmMachineryKind(int id)
    {
        if (id == ObjectID.MOTHERLODE_WHEEL_STRUT_FIXED)  return 1;
        if (id == ObjectID.MOTHERLODE_WHEEL_STRUT_BROKEN) return 2;
        if (id == ObjectID.MOTHERLODE_WHEEL_FIXED)        return 3;
        if (id == ObjectID.MOTHERLODE_WHEEL_BROKEN)       return 4;
        return 0;
    }

    // The wheel is what turns, so the wheel is what "is it flowing" asks
    // about. unknown is NOT flowing: a wheel nobody can see is not a wheel
    // that is going round, and treating it as one is how a module deposits
    // into a stopped machine.
    static String mlmFlowState(int wheelsTotal, int wheelsBroken)
    {
        if (wheelsTotal <= 0)            return "unknown";
        if (wheelsBroken <= 0)           return "flowing";
        if (wheelsBroken >= wheelsTotal) return "stopped";
        return "degraded";
    }

    private void mlmMachinerySpawn(GameObject o)
    {
        if (o == null) return;
        int id   = o.getId();
        int kind = mlmMachineryKind(id);
        if (kind == 0) return;
        boolean strut = kind <= 2;

        WorldPoint wp = o.getWorldLocation();
        if (wp == null) return;
        // A multi-tile GameObject is handed back by every tile it covers, and
        // the seed walk sees all of them. Keying on its OWN world location
        // collapses those into the one entry it deserves.
        long key = mlmKey(wp.getX(), wp.getY(), wp.getPlane());
        if (strut) mlmStruts.put(key, id);
        else       mlmWheels.put(key, id);
    }

    private void mlmMachineryDespawn(GameObject o)
    {
        if (o == null) return;
        int id = o.getId();
        WorldPoint wp = o.getWorldLocation();
        if (wp == null) return;
        long key = mlmKey(wp.getX(), wp.getY(), wp.getPlane());
        // Remove only when the id that left is the one on record. A break or a
        // repair arrives as a despawn of the old id followed by a spawn of the
        // new one in the same tick; removing blindly would be undone anyway,
        // but removing the wrong entry would not be.
        Integer s = mlmStruts.get(key);
        if (s != null && s == id) { mlmStruts.remove(key); return; }
        Integer w = mlmWheels.get(key);
        if (w != null && w == id) mlmWheels.remove(key);
    }

    private void mlmRespawnSample(int gap)
    {
        if (gap <= 0 || gap > MLM_RESPAWN_MAX_TICKS) return;
        mlmRespawn[mlmRespawnPos] = gap;
        mlmRespawnPos = (mlmRespawnPos + 1) % MLM_RESPAWN_HIST;
        if (mlmRespawnCount < MLM_RESPAWN_HIST) mlmRespawnCount++;
        mlmRespawnLast = gap;
    }

    // Called when the toggle goes off and when the client leaves the world.
    // The tile maps describe a scene that no longer exists, so they go. The
    // respawn samples and mlm_sack_max_seen are what this session has LEARNED
    // about the mine, and a logout does not unlearn it. The sack baseline is
    // dropped so the first read after coming back re-baselines instead of
    // reporting the whole absence as one delta.
    private void mlmReset()
    {
        mlmVeins.clear();
        mlmStruts.clear();
        mlmWheels.clear();
        mlmRegions         = null;
        mlmSeedPending     = true;
        mlmSeededTick      = -1;
        mlmSackLast        = -1;
        mlmSackDelta       = 0;
        mlmSackChangedTick = -1;
        mlmSackChangedMs   = -1;
        // The diff snapshots describe a scene and an inventory that are gone.
        // Kept, they would log the whole world changing on the next login.
        mlmPaydirtLast = -1;
        mlmFlight      = 0;
        mlmFlightSince = -1;
        mlmVeinPending.clear();
        mlmInvSeeded = false;
        mlmInvPrev.clear();
        mlmStrutPrev.clear();
        mlmWheelPrev.clear();
    }

    private static boolean mlmSameRegions(int[] a, int[] b)
    {
        if (a == null || b == null) return a == b;
        if (a.length != b.length)   return false;
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return false;
        return true;
    }

    // One full walk of the loaded scene. Costs the same as a single radius-52
    // scenery scan and happens on enable and on a region change only - never
    // per tick.
    private boolean mlmSeedScene(WorldView wv)
    {
        try
        {
            Tile[][][] tiles = wv.getScene().getTiles();
            if (tiles == null) return false;
            for (int p = 0; p < tiles.length; p++)
                for (int sx = 0; sx < tiles[p].length; sx++)
                    for (int sy = 0; sy < tiles[p][sx].length; sy++)
                    {
                        Tile t = tiles[p][sx][sy];
                        if (t == null) continue;
                        mlmVeinSpawn(t.getWallObject(), true);
                        GameObject[] gos = t.getGameObjects();
                        if (gos != null)
                            for (GameObject g : gos) mlmMachinerySpawn(g);
                    }
            mlmSeededTick = mlmTick();
            log.debug("GEVisualAid motherlode seed: {} vein tiles, {} struts, {} wheels",
                    mlmVeins.size(), mlmStruts.size(), mlmWheels.size());
            return true;
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid motherlode seed error: {}", t.getMessage());
            return false;
        }
    }

    private void updateMotherlode()
    {
        boolean on = false;
        try { on = config.motherlodeEnabled(); } catch (Throwable ignored) { }

        if (!on)
        {
            if (mlmWasEnabled) mlmReset();
            mlmWasEnabled = false;
            return;
        }
        if (!mlmWasEnabled)
        {
            // Turned on mid-session. Every spawn event so far was ignored, so
            // the maps describe nothing at all until the scene is walked - and
            // an empty map reads as "no struts", which is the wrong answer
            // rather than a missing one.
            mlmWasEnabled  = true;
            mlmSeedPending = true;
        }

        WorldView wv = null;
        try { wv = client.getTopLevelWorldView(); } catch (Throwable ignored) { }

        int[] regions = null;
        try { if (wv != null) regions = wv.getMapRegions(); } catch (Throwable ignored) { }
        if (!mlmSameRegions(regions, mlmRegions))
        {
            // A new scene. The old entries name tiles that no longer exist and
            // would go on being counted as struts and veins for ever.
            mlmVeins.clear();
            mlmStruts.clear();
            mlmWheels.clear();
            mlmRegions     = (regions == null) ? null : regions.clone();
            mlmSeedPending = true;
        }

        // 2.89 - the log switch, read here so the event subscribers never
        // touch config. Turning it on resets the diffs: a snapshot from
        // before the log existed would emit a page of phantom changes.
        boolean logWant = false;
        try { logWant = config.motherlodeLog(); } catch (Throwable ignored) { }
        if (logWant && !mlmLogOn)
        {
            mlmLogOn     = true;
            mlmLogCapHit = false;
            mlmInvSeeded = false;
            mlmInvPrev.clear();
            mlmStrutPrev.clear();
            mlmWheelPrev.clear();
            mlmLog("RUN", "logging started, plugin " + PLUGIN_OUTPUT_VERSION);
        }
        else if (!logWant && mlmLogOn)
        {
            mlmLog("RUN", "logging stopped");
            mlmLogOn = false;
            mlmLogFlush();
        }

        if (mlmSeedPending && wv != null)
        {
            boolean seeded = mlmSeedScene(wv);
            mlmSeedPending = !seeded;
            if (seeded)
                mlmLog("RUN", "scene seeded: vein tiles=" + mlmVeins.size()
                        + " struts=" + mlmStruts.size() + " wheels=" + mlmWheels.size());
        }

        int now = mlmTick();

        // Drop tiles whose object went away and never came back. A morph
        // despawns and respawns inside one tick, so anything still absent two
        // ticks later has genuinely left the scene.
        if (now >= 0)
        {
            java.util.Iterator<Map.Entry<Long, int[]>> it = mlmVeins.entrySet().iterator();
            while (it.hasNext())
            {
                int[] v = it.next().getValue();
                if (v[0] < 0 && v[2] >= 0 && now - v[2] > 2) it.remove();
            }
        }

        // Order matters: the deposit has to be seen BEFORE the sack is read,
        // so a delivery that lands on the same tick it was noticed is
        // cancelled out rather than left showing as outstanding.
        mlmPaydirtPoll(now);
        mlmSackPoll(now);
        mlmReportVeins(now);

        if (mlmLogOn)
        {
            mlmLogMachinery("STRUT", mlmStruts, mlmStrutPrev, 2);
            mlmLogMachinery("WHEEL", mlmWheels, mlmWheelPrev, 4);
            mlmLogInventory();
        }
        mlmLogFlush();
    }

    // A whole-scene resync is ONE event, not two hundred observations.
    private void mlmReportVeins(int now)
    {
        if (mlmVeinPending.isEmpty()) return;
        if (mlmVeinPending.size() > MLM_RESYNC_TRANSITIONS)
        {
            // Named, not swallowed. Silently dropping them would look
            // identical to the tracker having missed a scene load.
            mlmLog("SCENE", mlmVeinPending.size()
                    + " vein tiles changed in one tick - a scene rebuild, not"
                    + " mining. Not logged individually and NOT sampled.");
            mlmVeinPending.clear();
            return;
        }
        for (long[] p : mlmVeinPending)
        {
            int prev = (int) p[1], st = (int) p[2], gap = (int) p[3];
            if (gap > 0) mlmRespawnSample(gap);
            mlmLog("VEIN", mlmTileText(p[0]) + "  "
                    + (prev == 1 ? "active" : prev == 2 ? "depleted" : "new")
                    + " -> " + (st == 1 ? "active" : "depleted")
                    + (gap > 0 ? ("  after " + gap + "t") : ""));
        }
        mlmVeinPending.clear();
    }

    // Pay-dirt leaving the inventory is the ONLY witness to a deposit that
    // arrives before the sack moves. Everything downstream of "is there room
    // for another load" depends on it.
    private void mlmPaydirtPoll(int now)
    {
        int count = 0;
        try
        {
            ItemContainer c = client.getItemContainer(InventoryID.INV);
            if (c == null) return;                 // unreadable is not empty
            Item[] items = c.getItems();
            if (items == null) return;
            for (Item it : items)
            {
                if (it == null) continue;
                int id = it.getId();
                if (id <= 0) continue;
                if (mlmPaydirtId < 0)
                {
                    // Resolve the name to an id ONCE, then compare ids. The
                    // name is the thing that could be wrong, so it is worth
                    // checking every slot until it matches something.
                    if (MLM_PAYDIRT.equalsIgnoreCase(mlmItemName(id))) mlmPaydirtId = id;
                }
                if (id == mlmPaydirtId) count += it.getQuantity();
            }
        }
        catch (Throwable ignored) { return; }

        if (count > 0) mlmPaydirtSeen = true;

        if (mlmPaydirtLast < 0) { mlmPaydirtLast = count; return; }
        if (count < mlmPaydirtLast)
        {
            // Something left the inventory. At the hopper that is a deposit;
            // anywhere else it is a drop, and the log shows which.
            mlmFlight     += mlmPaydirtLast - count;
            mlmFlightSince = now;
            mlmLog("DEPOSIT", (mlmPaydirtLast - count) + " pay-dirt left the inventory,"
                    + " " + mlmFlight + " now in flight");
        }
        mlmPaydirtLast = count;
    }

    private void mlmSackPoll(int now)
    {
        int count = -1;
        try { count = client.getVarbitValue(VarbitID.MOTHERLODE_SACK_TRANSMIT); }
        catch (Throwable ignored) { }
        if (count < 0) return;

        if (count > mlmSackMaxSeen) mlmSackMaxSeen = count;

        if (mlmSackLast < 0)
        {
            // Baseline only. Nothing has been observed changing yet, and
            // saying so is the entire point of mlm_sack_witnessed.
            mlmSackLast        = count;
            mlmSackDelta       = 0;
            mlmSackChangedTick = now;
            mlmSackChangedMs   = System.currentTimeMillis();
            return;
        }
        if (count != mlmSackLast)
        {
            mlmSackDelta       = count - mlmSackLast;
            mlmSackLast        = count;
            mlmSackChangedTick = now;
            mlmSackChangedMs   = System.currentTimeMillis();
            mlmSackWitnessed   = true;

            mlmSackHistTick[mlmSackHistPos]  = now;
            mlmSackHistDelta[mlmSackHistPos] = mlmSackDelta;
            mlmSackHistPos = (mlmSackHistPos + 1) % MLM_SACK_HIST;
            if (mlmSackHistCount < MLM_SACK_HIST) mlmSackHistCount++;

            mlmLog("SACK", "count=" + count + "  " + mlmSigned(mlmSackDelta));

            if (mlmSackDelta > 0 && mlmFlight > 0)
            {
                if (mlmFlightSince >= 0 && now >= 0) mlmFlightLast = now - mlmFlightSince;
                mlmFlight = Math.max(0, mlmFlight - mlmSackDelta);
                mlmLog("DEPOSIT", "arrived after " + mlmFlightLast + "t, "
                        + mlmFlight + " still in flight");
            }
        }
    }

    // Chebyshev distance, matching how the scenery block ranks its own
    // results, so "dist_tiles" means the same thing in both places.
    private static int mlmDist(WorldPoint from, long key)
    {
        if (from == null) return 9999;
        int dx = Math.abs(from.getX() - mlmKeyX(key));
        int dy = Math.abs(from.getY() - mlmKeyY(key));
        return Math.max(dx, dy);
    }

    // Emits one indexed family of machinery, nearest first, and returns how
    // many it wrote. brokenKind is the mlmMachineryKind value that means
    // broken for this family. The index is a DISTANCE RANK re-dealt every
    // tick; world_x/world_y are the identity.
    private int mlmAppendMachinery(StringBuilder sb, String prefix,
                                   Map<Long, Integer> src, WorldPoint playerLoc,
                                   int brokenKind, StringBuilder human)
    {
        List<Object[]> rows = new ArrayList<>();
        for (Map.Entry<Long, Integer> e : src.entrySet())
            rows.add(new Object[]{ mlmDist(playerLoc, e.getKey()), e.getKey(), e.getValue() });
        rows.sort((a, b) -> Integer.compare((Integer) a[0], (Integer) b[0]));

        int n = Math.min(rows.size(), MLM_LIST_CAP);
        sb.append(prefix).append("count=").append(n).append("\n");
        for (int i = 0; i < n; i++)
        {
            Object[] r   = rows.get(i);
            long     key = (Long) r[1];
            int      id  = (Integer) r[2];
            String   k   = prefix + i + "_";
            sb.append(k).append("world_x=").append(mlmKeyX(key)).append("\n");
            sb.append(k).append("world_y=").append(mlmKeyY(key)).append("\n");
            sb.append(k).append("plane=").append(mlmKeyPlane(key)).append("\n");
            sb.append(k).append("dist_tiles=").append(r[0]).append("\n");
            sb.append(k).append("id=").append(id).append("\n");
            boolean broke = mlmMachineryKind(id) == brokenKind;
            sb.append(k).append("state=").append(broke ? "broken" : "ok").append("\n");
            human.append(String.format("          %4s  %-7s %d,%d,%d%n",
                    String.valueOf(r[0]), broke ? "BROKEN" : "ok",
                    mlmKeyX(key), mlmKeyY(key), mlmKeyPlane(key)));
        }
        return n;
    }

    private void appendMotherlode(StringBuilder sb, WorldPoint playerLoc)
    {
        int now = mlmTick();

        // ---- the sack: the whole answer to "how much room is left" ---------
        boolean big = false;
        try { big = client.getVarbitValue(VarbitID.MOTHERLODE_BIGGERSACK) > 0; }
        catch (Throwable ignored) { }

        int cap   = big ? MLM_SACK_LARGE_SIZE : MLM_SACK_SIZE;
        int count = mlmSackLast;
        int space = count < 0 ? -1 : Math.max(0, cap - count);
        int still = (mlmSackChangedTick < 0 || now < 0)
                ? -1 : Math.max(0, now - mlmSackChangedTick);
        int flightTicks = (mlmFlightSince < 0 || now < 0)
                ? -1 : Math.max(0, now - mlmFlightSince);

        sb.append("mlm_sack_count=").append(count).append("\n");
        sb.append("mlm_sack_capacity=").append(cap).append("\n");
        sb.append("mlm_sack_space=").append(space).append("\n");
        sb.append("mlm_sack_full=").append(count >= 0 && space == 0).append("\n");
        sb.append("mlm_sack_upgraded=").append(big).append("\n");
        sb.append("mlm_sack_max_seen=").append(mlmSackMaxSeen).append("\n");
        sb.append("mlm_sack_delta=").append(mlmSackDelta).append("\n");
        sb.append("mlm_sack_witnessed=").append(mlmSackWitnessed).append("\n");
        sb.append("mlm_sack_changed_tick=").append(mlmSackChangedTick).append("\n");
        sb.append("mlm_sack_changed_ms=").append(mlmSackChangedMs).append("\n");
        sb.append("mlm_sack_still_ticks=").append(still).append("\n");
        sb.append("mlm_sack_state=").append(
                mlmSackStateName(count, still, mlmFlight, flightTicks)).append("\n");
        // The deposit half. mlm_sack_space on its own is a trap for the
        // twelve ticks after a deposit; space minus flight is the number a
        // consumer can actually act on.
        sb.append("mlm_paydirt_inv=").append(mlmPaydirtLast).append("\n");
        sb.append("mlm_paydirt_name=").append(MLM_PAYDIRT).append("\n");
        sb.append("mlm_paydirt_seen=").append(mlmPaydirtSeen).append("\n");
        sb.append("mlm_flight_amount=").append(mlmFlight).append("\n");
        sb.append("mlm_flight_ticks=").append(flightTicks).append("\n");
        sb.append("mlm_flight_last_ticks=").append(mlmFlightLast).append("\n");
        sb.append("mlm_flight_max_ticks=").append(MLM_FLIGHT_MAX_TICKS).append("\n");
        sb.append("mlm_sack_space_settled=")
          .append(space < 0 ? -1 : Math.max(0, space - mlmFlight)).append("\n");
        sb.append("mlm_sack_settle_ticks=").append(MLM_SETTLE_TICKS).append("\n");
        sb.append("mlm_sack_changes=").append(mlmSackHistCount).append("\n");
        // RAW, newest first, no mean. The gap between two test deposits
        // minutes apart is not an arrival interval, and averaging it in would
        // produce a confident number describing nothing - the same reason the
        // game clock publishes its intervals rather than a summary of them.
        sb.append("mlm_sack_history=")
          .append(mlmSackHistory(mlmSackHistTick, mlmSackHistDelta,
                                 mlmSackHistPos, mlmSackHistCount)).append("\n");

        // ---- the machine: the whole answer to "is it flowing" --------------
        int sTotal = mlmStruts.size(), sBroken = 0;
        for (Integer id : mlmStruts.values())
            if (id != null && mlmMachineryKind(id) == 2) sBroken++;
        int wTotal = mlmWheels.size(), wBroken = 0;
        for (Integer id : mlmWheels.values())
            if (id != null && mlmMachineryKind(id) == 4) wBroken++;

        // Off the WHEELS, not the struts. A strut is the cause and the thing
        // you would hammer; a stopped wheel is the effect, and the effect is
        // what decides whether pay-dirt reaches the sack.
        String flow = mlmFlowState(wTotal, wBroken);

        sb.append("mlm_strut_total=").append(sTotal).append("\n");
        sb.append("mlm_strut_broken=").append(sBroken).append("\n");
        sb.append("mlm_strut_ok=").append(sTotal - sBroken).append("\n");
        sb.append("mlm_wheel_total=").append(wTotal).append("\n");
        sb.append("mlm_wheel_broken=").append(wBroken).append("\n");
        sb.append("mlm_wheel_ok=").append(wTotal - wBroken).append("\n");
        sb.append("mlm_flow_state=").append(flow).append("\n");

        StringBuilder hStruts = new StringBuilder();
        StringBuilder hWheels = new StringBuilder();
        int sn = mlmAppendMachinery(sb, "mlm_strut_", mlmStruts, playerLoc, 2, hStruts);
        int wn = mlmAppendMachinery(sb, "mlm_wheel_", mlmWheels, playerLoc, 4, hWheels);

        // ---- veins ---------------------------------------------------------
        int active = 0, depleted = 0, absent = 0;
        List<Object[]> deps = new ArrayList<>();
        for (Map.Entry<Long, int[]> e : mlmVeins.entrySet())
        {
            int[] v = e.getValue();
            if      (v[0] == 1) active++;
            else if (v[0] == 2)
            {
                depleted++;
                deps.add(new Object[]{ mlmDist(playerLoc, e.getKey()), e.getKey(), v[1], v[3] });
            }
            else absent++;
        }

        boolean up = false;
        try { up = client.getVarbitValue(VarbitID.MOTHERLODE_IN_RESTRICTED_AREA) > 0; }
        catch (Throwable ignored) { }

        sb.append("mlm_vein_count=").append(active).append("\n");
        sb.append("mlm_vein_depleted=").append(depleted).append("\n");
        sb.append("mlm_vein_absent=").append(absent).append("\n");
        sb.append("mlm_tracked_tiles=").append(mlmVeins.size()).append("\n");
        sb.append("mlm_seeded_tick=").append(mlmSeededTick).append("\n");
        sb.append("mlm_in_mine=").append(sTotal > 0 || wTotal > 0 || !mlmVeins.isEmpty()).append("\n");
        sb.append("mlm_upstairs=").append(up).append("\n");

        // The one thing the game does not expose, said out loud rather than
        // left to be inferred from a key that is not there.
        sb.append("mlm_vein_life_source=none\n");

        // ---- the observed respawn gap, which IS a real countdown -----------
        int  samples = mlmRespawnCount;
        long sum = 0;
        int  mn = -1, mx = -1;
        for (int i = 0; i < samples; i++)
        {
            int v = mlmRespawn[i];
            sum += v;
            if (mn < 0 || v < mn) mn = v;
            if (v > mx) mx = v;
        }
        int     mean  = samples == 0 ? -1 : (int) (sum / samples);
        boolean etaOk = samples >= MLM_ETA_MIN_SAMPLES && mean > 0;

        sb.append("mlm_respawn_samples=").append(samples).append("\n");
        sb.append("mlm_respawn_mean_ticks=").append(mean).append("\n");
        sb.append("mlm_respawn_min_ticks=").append(mn).append("\n");
        sb.append("mlm_respawn_max_ticks=").append(mx).append("\n");
        sb.append("mlm_respawn_last_ticks=").append(mlmRespawnLast).append("\n");
        sb.append("mlm_eta_source=").append(etaOk ? "observed" : "too_few_samples").append("\n");
        sb.append("mlm_respawn_spread_ticks=")
          .append(mn < 0 || mx < 0 ? -1 : (mx - mn)).append("\n");
        // RAW, newest first. The first three real samples were 34t, 102t and
        // 175t - a five-fold spread, which a mean hides completely. The list
        // is what tells a consumer the eta is not worth planning on.
        sb.append("mlm_respawn_history=")
          .append(mlmIntList(mlmRespawn, mlmRespawnPos, samples)).append("\n");

        deps.sort((a, b) -> Integer.compare((Integer) a[0], (Integer) b[0]));
        StringBuilder hDeps = new StringBuilder();
        int dn = Math.min(deps.size(), MLM_LIST_CAP);
        sb.append("mlm_dep_count=").append(dn).append("\n");
        for (int i = 0; i < dn; i++)
        {
            Object[] d      = deps.get(i);
            long     key    = (Long) d[1];
            int      sinceT = (Integer) d[2];
            boolean  seed   = ((Integer) d[3]) != 0;
            int      since  = (now < 0 || sinceT < 0) ? -1 : now - sinceT;
            int      eta    = (!etaOk || since < 0 || seed) ? -1 : Math.max(0, mean - since);
            String   k      = "mlm_dep_" + i + "_";
            sb.append(k).append("world_x=").append(mlmKeyX(key)).append("\n");
            sb.append(k).append("world_y=").append(mlmKeyY(key)).append("\n");
            sb.append(k).append("plane=").append(mlmKeyPlane(key)).append("\n");
            sb.append(k).append("dist_tiles=").append(d[0]).append("\n");
            sb.append(k).append("since_ticks=").append(since).append("\n");
            sb.append(k).append("eta_ticks=").append(eta).append("\n");
            sb.append(k).append("eta_ms=").append(eta < 0 ? -1 : eta * MLM_TICK_MS).append("\n");
            // A seeded tile was ALREADY depleted when the scene was walked, so
            // "since" is when we started looking, not when it died. Its eta
            // would read as confidently as any other and be wrong, so it is
            // withheld and this field says which kind of number it is.
            sb.append(k).append("timed_from=").append(seed ? "first_sight" : "depletion").append("\n");
            hDeps.append(String.format("          %4s  %5s  %5s   %d,%d,%d%s%n",
                    String.valueOf(d[0]),
                    since < 0 ? "-" : (since + "t"),
                    eta   < 0 ? "-" : (eta   + "t"),
                    mlmKeyX(key), mlmKeyY(key), mlmKeyPlane(key),
                    seed ? "   (first sight - not timed)" : ""));
        }

        // ---- the human page, from the same numbers the feed just used ------
        // Built here rather than in the HTTP handler for the reason every
        // other geometry block is: the HTTP thread must never read the client.
        StringBuilder r = new StringBuilder(1024);
        r.append("GEVisualAid ").append(PLUGIN_OUTPUT_VERSION)
         .append("  Motherlode Mine        game tick ").append(now).append("\n\n");

        if (sTotal == 0 && wTotal == 0 && mlmVeins.isEmpty())
        {
            // Naming which kind of nothing this is. "Not in the mine" and
            // "the scene was never walked" look identical as an empty page
            // and are different repairs.
            r.append("Nothing from the mine is in the loaded scene.\n\n")
             .append("Either you are not at the Motherlode Mine, or the scene has not\n")
             .append("been walked yet. The walk happens on enable and on any change of\n")
             .append("map region.\n\n")
             .append("  seeded at tick ").append(mlmSeededTick)
             .append(mlmSeededTick < 0 ? "  (never - this is the fault)" : "").append("\n")
             .append("  sack varbit still readable from anywhere: ").append(count).append("\n");
        }
        else
        {
            r.append(String.format("SACK      %d / %d      space %d       %s (steady %s)%n",
                    count, cap, space,
                    mlmSackStateName(count, still, mlmFlight, flightTicks),
                    still < 0 ? "unknown" : (still + " ticks")));
            r.append(String.format("DEPOSIT   %s,  %d in flight%s%n",
                    mlmPaydirtSeen ? (mlmPaydirtLast + " " + MLM_PAYDIRT + " carried")
                                   : ("no " + MLM_PAYDIRT + " seen this session"),
                    mlmFlight,
                    mlmFlight > 0 ? ("  for " + flightTicks + "t") : ""));
            r.append(String.format("          room to deposit into RIGHT NOW: %d"
                            + "  (space minus what is already on its way)%n",
                    space < 0 ? -1 : Math.max(0, space - mlmFlight)));
            if (mlmFlightLast >= 0)
                r.append(String.format("          last delivery took %dt%n", mlmFlightLast));
            r.append(String.format("          last change %+d at tick %d      most seen this session %d%n",
                    mlmSackDelta, mlmSackChangedTick, mlmSackMaxSeen));
            r.append("          seen changing this session: ")
             .append(mlmSackWitnessed ? "YES" : "NO - nothing has been observed moving yet")
             .append("\n");
            if (mlmSackHistCount > 0)
            {
                r.append("ARRIVALS  newest first, tick:amount   (settled = ")
                 .append(MLM_SETTLE_TICKS).append(" steady ticks, UNMEASURED)\n          ")
                 .append(mlmSackHistory(mlmSackHistTick, mlmSackHistDelta,
                                        mlmSackHistPos, mlmSackHistCount))
                 .append("\n          Deposit a FULL inventory and read this line: one entry\n")
                 .append("          means it lands in a lump, several mean it trickles and the\n")
                 .append("          settle threshold has to clear the biggest gap between them.\n");
            }
            r.append("\n");

            r.append(String.format("FLOW      %s  -  %d of %d water wheel(s) stopped%n",
                    flow, wBroken, wTotal));
            if (wBroken > 0)
                r.append("          Pay-dirt still goes IN. A stopped wheel delays it in\n")
                 .append("          the hopper, it does not lose it - the sack fills again\n")
                 .append("          once the struts are repaired.\n");
            if (wn > 0) r.append("WHEELS    dist  state   tile\n").append(hWheels);
            r.append(String.format("STRUTS    %d ok, %d broken%n", sTotal - sBroken, sBroken));
            if (sn > 0) r.append("          dist  state   tile\n").append(hStruts);
            r.append("\n");

            r.append(String.format("VEINS     %d active, %d depleted, %d tiles tracked, seeded at tick %d%n",
                    active, depleted, mlmVeins.size(), mlmSeededTick));
            r.append("          There is NO countdown for the vein you are MINING. The game\n")
             .append("          does not publish one, and neither does RuneLite's own\n")
             .append("          Motherlode plugin. The eta below is for a DEPLETED vein\n")
             .append("          coming back, and it is measured here, not looked up.\n\n");

            r.append(String.format("RESPAWN   %d sample(s)   mean %s   min %s   max %s   last %s%n",
                    samples,
                    mean < 0 ? "-" : (mean + "t"), mn < 0 ? "-" : (mn + "t"),
                    mx   < 0 ? "-" : (mx   + "t"),
                    mlmRespawnLast < 0 ? "-" : (mlmRespawnLast + "t")));
            if (samples > 0)
                r.append("          raw, newest first: ")
                 .append(mlmIntList(mlmRespawn, mlmRespawnPos, samples)).append("\n");
            if (!etaOk)
                r.append("          Not enough samples for an eta yet (need ")
                 .append(MLM_ETA_MIN_SAMPLES).append("). Shown as - below.\n");
            if (mn >= 0 && mx > mn * 2)
                r.append("          NOTE: the spread is wider than 2x. An eta off this\n")
                 .append("          mean is not worth planning a click on - find another\n")
                 .append("          active vein rather than waiting for this one.\n");
            if (dn > 0) r.append("DEPLETED  dist  since    eta   tile\n").append(hDeps);

            r.append("\nLOG       ").append(mlmLogOn ? "recording" : "off")
             .append(mlmLogCapHit ? " - STOPPED, 4MB cap hit" : "")
             .append(mlmLogPath.isEmpty() ? "  (no output folder set)" : ("  " + mlmLogPath))
             .append(mlmLogBytes < 0 ? "" : ("  " + mlmLogBytes + " bytes"))
             .append("\n          read it at /motherlode?log   wipe it with /motherlode?log=clear\n");
        }
        mlmReportBlock = r.toString();
    }

    private static String mlmTileText(long key)
    {
        return mlmKeyX(key) + "," + mlmKeyY(key) + "," + mlmKeyPlane(key);
    }

    private static String mlmSigned(int n) { return (n > 0 ? "+" : "") + n; }

    // The client names its own items. No table, and an item this plugin has
    // never heard of still logs correctly.
    private String mlmItemName(int id)
    {
        try
        {
            String n = itemManager.getItemComposition(id).getName();
            if (n != null && !n.isEmpty()) return n;
        }
        catch (Throwable ignored) { }
        return "item " + id;
    }

    // Buffered, then written once per tick. Called from the client thread
    // only - the same rule as everything else that reads the scene.
    private void mlmLog(String kind, String text)
    {
        if (!mlmLogOn || mlmLogCapHit) return;
        mlmLogPending.append(java.time.LocalDateTime.now().format(MLM_LOG_TS))
                     .append(" t=").append(mlmTick())
                     .append(String.format(" %-5s ", kind))
                     .append(text).append("\n");
    }

    private void mlmLogFlush()
    {
        if (mlmLogPending.length() == 0) return;
        try
        {
            // The file is resolved BEFORE the buffer is drained. Draining
            // first and then finding nowhere to write would throw the lines
            // away silently, which is the same shape as a logger that is on
            // and recording nothing - the exact failure this whole feature
            // exists to avoid.
            java.io.File f = mlmLogFile();
            if (f == null)
            {
                if (!mlmLogWarned)
                {
                    mlmLogWarned = true;
                    log.warn("GEVisualAid motherlode log: no output folder set, "
                            + "nothing is being written");
                }
                mlmLogPending.setLength(0);
                return;
            }
            mlmLogWarned = false;
            String text = mlmLogPending.toString();
            mlmLogPending.setLength(0);
            if (f.length() > MLM_LOG_MAX_BYTES)
            {
                mlmLogCapHit = true;
                text += "-- LOG STOPPED: " + MLM_LOG_MAX_BYTES
                     + " byte cap reached. Clear it with /motherlode?log=clear --\n";
            }
            try (java.io.FileWriter w = new java.io.FileWriter(f, true)) { w.write(text); }
            mlmLogBytes = f.length();
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid motherlode log write failed: {}", t.getMessage());
        }
    }

    // Deliberately NOT gated on fileOutputEnabled: this is its own feature
    // with its own switch, and a log that silently does nothing because an
    // unrelated setting is off is the trap this file keeps recording.
    private java.io.File mlmLogFile()
    {
        try
        {
            String folder = config.outputFolder();
            if (folder == null || folder.trim().isEmpty()) { mlmLogPath = ""; return null; }
            if (!folder.endsWith("\\") && !folder.endsWith("/")) folder += "\\";
            java.io.File dir = new java.io.File(folder);
            if (!dir.exists()) dir.mkdirs();
            java.io.File f = new java.io.File(dir, "motherlode_log.txt");
            mlmLogPath = f.getAbsolutePath();
            return f;
        }
        catch (Throwable t) { mlmLogPath = ""; return null; }
    }

    // One family of machinery, diffed against last tick. The first fill after
    // a seed is adopted SILENTLY: the RUN line already said how many there
    // are, and forty lines saying "everything is fine" is how a log stops
    // being read.
    private void mlmLogMachinery(String kind, Map<Long, Integer> cur,
                                 Map<Long, Integer> prev, int brokenKind)
    {
        if (!prev.isEmpty())
        {
            for (Map.Entry<Long, Integer> e : cur.entrySet())
            {
                Integer was = prev.get(e.getKey());
                if (was != null && was.intValue() == e.getValue().intValue()) continue;
                String to   = mlmMachineryKind(e.getValue()) == brokenKind ? "BROKEN" : "ok";
                String from = was == null ? "appeared"
                        : (mlmMachineryKind(was) == brokenKind ? "BROKEN" : "ok");
                mlmLog(kind, mlmTileText(e.getKey()) + "  " + from + " -> " + to
                        + "  (id " + e.getValue() + ")");
            }
            for (Long key : prev.keySet())
                if (!cur.containsKey(key)) mlmLog(kind, mlmTileText(key) + "  left the scene");
        }
        prev.clear();
        prev.putAll(cur);
    }

    // Every item whose count moved, by name. Noisy while mining on purpose -
    // that noise is the pay-dirt arriving, and it is the timeline the sack
    // lines have to be read against.
    private void mlmLogInventory()
    {
        Map<Integer, Integer> now = new HashMap<>();
        try
        {
            ItemContainer c = client.getItemContainer(InventoryID.INV);
            // No container is NOT an empty inventory. Treating it as one
            // would log every carried item vanishing and coming back.
            if (c == null) return;
            Item[] items = c.getItems();
            if (items == null) return;
            for (Item it : items)
            {
                if (it == null) continue;
                int id = it.getId();
                if (id <= 0) continue;
                int q = it.getQuantity();
                Integer had = now.get(id);
                now.put(id, had == null ? q : had + q);
            }
        }
        catch (Throwable ignored) { return; }

        if (!mlmInvSeeded)
        {
            mlmInvPrev.clear();
            mlmInvPrev.putAll(now);
            mlmInvSeeded = true;
            return;
        }

        HashSet<Integer> ids = new HashSet<>(now.keySet());
        ids.addAll(mlmInvPrev.keySet());
        for (Integer id : ids)
        {
            Integer pa = mlmInvPrev.get(id), pb = now.get(id);
            int a = pa == null ? 0 : pa, b = pb == null ? 0 : pb;
            if (a == b) continue;
            mlmLog("INV", mlmItemName(id) + "  " + a + " -> " + b
                    + "  (" + mlmSigned(b - a) + ")");
        }
        mlmInvPrev.clear();
        mlmInvPrev.putAll(now);
    }

    // Newest first, comma separated. Same ring arithmetic as the sack history
    // and the same reason for existing: a summary of a five-fold spread is a
    // confident number describing nothing.
    static String mlmIntList(int[] arr, int pos, int count)
    {
        if (arr == null || count <= 0 || arr.length <= 0) return "";
        int cap = arr.length;
        int n   = Math.min(count, cap);
        StringBuilder out = new StringBuilder();
        for (int i = 1; i <= n; i++)
        {
            int idx = ((pos - i) % cap + cap) % cap;
            if (out.length() > 0) out.append(",");
            out.append(arr[idx]);
        }
        return out.toString();
    }

    // Newest first, as "tick:+delta" pairs. Pulled out of the emit path so a
    // checker can drive the ring-buffer arithmetic directly - an off-by-one
    // here would drop the most recent arrival, which is the one that decides
    // whether a deposit has finished landing.
    static String mlmSackHistory(int[] ticks, int[] deltas, int pos, int count)
    {
        if (ticks == null || deltas == null || count <= 0) return "";
        int cap = Math.min(ticks.length, deltas.length);
        if (cap <= 0) return "";
        int n = Math.min(count, cap);
        StringBuilder out = new StringBuilder();
        for (int i = 1; i <= n; i++)
        {
            int idx = ((pos - i) % cap + cap) % cap;
            if (out.length() > 0) out.append(",");
            out.append(ticks[idx]).append(":")
               .append(deltas[idx] > 0 ? "+" : "").append(deltas[idx]);
        }
        return out.toString();
    }

    // The one place the sack state name is decided, so the feed line and the
    // page can never disagree about whether a deposit has landed.
    // in_flight and queued OUTRANK settled, because they are the two answers
    // a steadiness threshold can never give. For the twelve ticks after a
    // deposit the count has not moved for ages - "settled" is exactly what it
    // looks like, and exactly what it is not.
    //
    // `queued` WAS `flight_lost` UNTIL 2.91, AND THAT NAME WAS WRONG. Josh,
    // watching a broken machine rather than describing one: "it can still
    // deposit, and carry on mining, its just it sits in the hopper until its
    // repaired then moves down to the sack." NOTHING IS LOST. The pay-dirt is
    // in the hopper and lands the moment the struts are fixed.
    //
    // The distinction matters because a consumer acts on it: "lost" reads as
    // a reason to stop depositing, and the skiller did exactly that and sat
    // on a full inventory. "queued" reads as a reason to carry on. Neither
    // number changed - only the word - and the word was the whole behaviour.
    static String mlmSackStateName(int count, int stillTicks, int flight, int flightTicks)
    {
        if (count < 0)                        return "unreadable";
        if (flight > 0 && flightTicks >= 0 && flightTicks <= MLM_FLIGHT_MAX_TICKS)
                                              return "in_flight";
        if (flight > 0)                       return "queued";
        if (stillTicks < 0)                   return "unknown";
        if (stillTicks < MLM_SETTLE_TICKS)    return "settling";
        return "settled";
    }

    // -----------------------------------------------------------------------
    // Blast Furnace game state (V2.46). Pure varbit reads — independent of
    // both the Easy Blast Furnace plugin and RuneLite's own Blast Furnace
    // plugin, since the varbits are what those read too.
    // -----------------------------------------------------------------------
    private void appendBlastFurnaceState(StringBuilder sb)
    {
        // ---- coffer ----
        int coffer = -1;
        try { coffer = client.getVarbitValue(BF_VB_COFFER); } catch (Throwable ignored) { }
        sb.append("bf_coffer_gp=").append(coffer).append("\n");
        long cofferSecs = coffer < 0 ? -1
                : (long) (coffer / BF_COST_PER_HOUR * 3600);
        sb.append("bf_coffer_seconds=").append(cofferSecs).append("\n");
        sb.append("bf_coffer_time=").append(cofferSecs < 0 ? "" : formatHms(cofferSecs)).append("\n");

        // ---- dispenser ----
        // BLAST_FURNACE_BARS_HOT: 0 idle, 1 ore cooking, 2 bars hot (ice
        // gloves needed), 3 bars cooled.
        int disp = -1;
        try { disp = client.getVarbitValue(BF_VB_BARS_HOT); } catch (Throwable ignored) { }
        String dispName;
        switch (disp)
        {
            case 0:  dispName = "empty";      break;
            case 1:  dispName = "cooking";    break;
            case 2:  dispName = "bars_hot";   break;
            case 3:  dispName = "bars_cool";  break;
            default: dispName = "unknown";    break;
        }
        sb.append("bf_dispenser_state=").append(disp).append("\n");
        sb.append("bf_dispenser_label=").append(dispName).append("\n");
        sb.append("bf_bars_ready=").append(disp == 2 || disp == 3).append("\n");
        sb.append("bf_needs_ice_gloves=").append(disp == 2).append("\n");
        sb.append("bf_belt_busy=").append(disp == 1).append("\n");

        try { sb.append("bf_coal_required=").append(client.getVarbitValue(BF_VB_COAL_NEEDED)).append("\n"); }
        catch (Throwable t) { sb.append("bf_coal_required=-1\n"); }
        try { sb.append("bf_temperature=").append(client.getVarbitValue(BF_VB_TEMPERATURE)).append("\n"); }
        catch (Throwable t) { sb.append("bf_temperature=-1\n"); }
        try { sb.append("bf_pipe_broken=").append(client.getVarbitValue(BF_VB_BROKEN_PIPE) > 0).append("\n"); }
        catch (Throwable t) { sb.append("bf_pipe_broken=false\n"); }
        try { sb.append("bf_fuel_low=").append(client.getVarbitValue(BF_VB_FUEL_LOW) > 0).append("\n"); }
        catch (Throwable t) { sb.append("bf_fuel_low=false\n"); }

        // ---- furnace contents: only non-zero entries, to keep this small ----
        StringBuilder names = new StringBuilder();
        StringBuilder lines = new StringBuilder();
        int kinds = 0, ores = 0, bars = 0;
        for (String[] c : BF_CONTENTS)
        {
            int qty;
            try { qty = client.getVarbitValue(Integer.parseInt(c[1])); }
            catch (Throwable t) { continue; }
            if (qty <= 0) continue;
            kinds++;
            if (c[0].endsWith("_ore")) ores += qty; else bars += qty;
            if (names.length() > 0) names.append(",");
            names.append(c[0]);
            lines.append("bf_contents_").append(c[0]).append("=").append(qty).append("\n");
        }
        sb.append("bf_contents_count=").append(kinds).append("\n");
        sb.append("bf_contents_names=").append(names).append("\n");
        sb.append("bf_ore_total=").append(ores).append("\n");
        sb.append("bf_bar_total=").append(bars).append("\n");
        sb.append(lines);

        // ---- foreman fee ----
        // Required under Smithing 60, lasts ten minutes, tracked by
        // RuneLite's ForemanTimer infobox.
        int smith = -1;
        try { smith = client.getRealSkillLevel(Skill.SMITHING); } catch (Throwable ignored) { }
        boolean needed = smith >= 0 && smith < 60;
        sb.append("bf_smithing_level=").append(smith).append("\n");
        sb.append("bf_foreman_needed=").append(needed).append("\n");

        long left = -1;
        try
        {
            if (infoBoxManager != null)
            {
                List<InfoBox> boxes = infoBoxManager.getInfoBoxes();
                if (boxes != null)
                    for (InfoBox ib : boxes)
                    {
                        if (ib == null) continue;
                        if (!"ForemanTimer".equals(ib.getClass().getSimpleName())) continue;
                        if (!(ib instanceof Timer)) continue;
                        Instant end = ((Timer) ib).getEndTime();
                        if (end == null) continue;
                        left = Math.max(0, Duration.between(Instant.now(), end).getSeconds());
                    }
            }
        }
        catch (Throwable ignored) { }
        sb.append("bf_foreman_seconds=").append(left).append("\n");
        // Unpaid only counts as a problem for accounts that actually need it.
        sb.append("bf_foreman_paid=").append(left > 0).append("\n");
        sb.append("bf_foreman_expired=").append(needed && left <= 0).append("\n");
    }

    private String formatHms(long seconds)
    {
        long h = seconds / 3600;
        long m = (seconds % 3600) / 60;
        long s = seconds % 60;
        return h > 0 ? (h + "h " + m + "m " + s + "s") : (m + "m " + s + "s");
    }

    private void appendBlastFurnace(StringBuilder sb, WorldView wv, WorldPoint playerLoc,
                                    int playerYaw, boolean canvasOk,
                                    int ox, int oy, double dsx, double dsy, Rectangle clip)
    {
        boolean linked = false;
        try { linked = (bfHandler != null && bfGetSteps != null) || linkBlastFurnace(); }
        catch (Throwable ignored) { }

        sb.append("bf_plugin_found=").append(linked).append("\n");
        if (!linked) { sb.append("bf_step_count=0\n"); return; }

        boolean atFurnace = false;
        try { if (bfEnabled != null) atFurnace = Boolean.TRUE.equals(bfEnabled.invoke(bfPlugin)); }
        catch (Throwable ignored) { }
        sb.append("bf_at_furnace=").append(atFurnace).append("\n");

        try
        {
            Object m = bfGetMethod.invoke(bfHandler);
            sb.append("bf_method=")
              .append(m == null ? "" : m.getClass().getSimpleName()).append("\n");
        }
        catch (Throwable ignored) { sb.append("bf_method=\n"); }

        Object[] steps = null;
        try
        {
            Object s = bfGetSteps.invoke(bfHandler);
            if (s instanceof Object[]) steps = (Object[]) s;
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid blast furnace read error: {}", t.getMessage());
        }

        int n = steps == null ? 0 : steps.length;
        sb.append("bf_step_count=").append(n).append("\n");
        if (n == 0) return;

        for (int i = 0; i < n && i < 6; i++)
            emitBlastFurnaceStep(sb, "bf_step_" + i + "_", steps[i],
                    wv, playerLoc, playerYaw, canvasOk, ox, oy, dsx, dsy, clip);
    }

    private void emitBlastFurnaceStep(StringBuilder sb, String k, Object step,
                                      WorldView wv, WorldPoint playerLoc, int playerYaw,
                                      boolean canvasOk, int ox, int oy,
                                      double dsx, double dsy, Rectangle clip)
    {
        String  type    = "unknown";
        String  tooltip = "";
        String  state   = "not_found";
        String  detail  = "";
        int[]   box     = null;
        int     wx = -1, wy = -1, wp = -1;

        try
        {
            if (step == null) { sb.append(k).append("type=none\n"); return; }
            try
            {
                Object t = bfTooltip.invoke(step);
                tooltip = t == null ? "" : t.toString().replace("\n", " ");
            }
            catch (Throwable ignored) { }

            String cn = step.getClass().getSimpleName();

            if ("ObjectStep".equals(cn) && bfObjectId != null)
            {
                type = "object";
                int id = (Integer) bfObjectId.invoke(step);
                detail = Integer.toString(id);

                // Through the plugin's own ObjectManager, which caches the
                // conveyor/dispenser/chest as they spawn.
                Object go = bfObjGet == null ? null : bfObjGet.invoke(bfObjects, id);
                if (go instanceof TileObject)
                {
                    TileObject to = (TileObject) go;
                    WorldPoint w = to.getWorldLocation();
                    if (w != null) { wx = w.getX(); wy = w.getY(); wp = w.getPlane(); }

                    Shape shape = null;
                    try { shape = to.getClickbox(); } catch (Throwable ignored) { }
                    if (shape == null && to instanceof GameObject)
                        try { shape = ((GameObject) to).getConvexHull(); } catch (Throwable ignored) { }
                    box = shapeBox(shape, canvasOk, ox, oy, dsx, dsy, clip);
                    if (box != null) state = "ok";
                    else if (w != null)
                    {
                        Object[] rt = resolveTile(wv, wx, wy, wp,
                                canvasOk, ox, oy, dsx, dsy, clip);
                        box   = (int[]) rt[1];
                        state = box != null ? "ok_tile" : (String) rt[0];
                    }
                }
            }
            else if ("TileStep".equals(cn) && bfWorldPoint != null)
            {
                type = "tile";
                Object w = bfWorldPoint.invoke(step);
                if (w instanceof WorldPoint)
                {
                    wx = ((WorldPoint) w).getX();
                    wy = ((WorldPoint) w).getY();
                    wp = ((WorldPoint) w).getPlane();
                    detail = wx + ":" + wy;
                    Object[] rt = resolveTile(wv, wx, wy, wp,
                            canvasOk, ox, oy, dsx, dsy, clip);
                    box   = (int[]) rt[1];
                    state = box != null ? "ok" : (String) rt[0];
                }
            }
            else if ("WidgetStep".equals(cn) && bfWidgetId != null)
            {
                type = "widget";
                int packed = (Integer) bfWidgetId.invoke(step);
                int group  = packed >>> 16;          // packed = group << 16 | child
                int child  = packed & 0xFFFF;
                detail = group + ":" + child;
                Rectangle r = widgetBounds(client.getWidget(group, child));
                box   = boundsBox(r, canvasOk, ox, oy, dsx, dsy);
                state = box != null ? "ok" : "hidden";
            }
            else if ("ItemStep".equals(cn) && bfItemIds != null)
            {
                type = "item";
                int[] ids = (int[]) bfItemIds.invoke(step);
                StringBuilder d = new StringBuilder();
                if (ids != null)
                    for (int id : ids)
                    {
                        if (d.length() > 0) d.append("|");
                        d.append(id);
                    }
                detail = d.toString();

                Rectangle r = findItemWidget(ids);
                box   = boundsBox(r, canvasOk, ox, oy, dsx, dsy);
                state = box != null ? "ok" : "not_visible";
            }
        }
        catch (Throwable ignored) { state = "error"; }

        Object[] bear = (playerLoc != null && wx >= 0)
                ? bearingTo(playerLoc, wx, wy, playerYaw)
                : new Object[]{ -1, -1, -999, "UNKNOWN" };

        sb.append(k).append("type=").append(type).append("\n");
        sb.append(k).append("tooltip=").append(tooltip).append("\n");
        sb.append(k).append("detail=").append(detail).append("\n");
        sb.append(k).append("world_x=").append(wx).append("\n");
        sb.append(k).append("world_y=").append(wy).append("\n");
        sb.append(k).append("plane=").append(wp).append("\n");
        sb.append(k).append("state=").append(state).append("\n");
        sb.append(k).append("visible=").append(box != null).append("\n");
        appendBox(sb, k, box);
        sb.append(k).append("direction=").append(bear[3]).append("\n");
    }

    // Bounds of a widget, or null when hidden / absent.
    private Rectangle widgetBounds(Widget w)
    {
        try
        {
            if (w == null || w.isHidden()) return null;
            Rectangle r = w.getBounds();
            return (r == null || r.width <= 0 || r.height <= 0) ? null : r;
        }
        catch (Throwable t) { return null; }
    }

    // Canvas-space Rectangle -> the standard ten-int desktop-pixel box.
    private int[] boundsBox(Rectangle r, boolean canvasOk,
                            int ox, int oy, double dsx, double dsy)
    {
        if (r == null || !canvasOk) return null;
        int cx = r.x + r.width / 2;
        int cy = r.y + r.height / 2;
        // Inset a couple of pixels so a click never lands on the border.
        int ix = r.width  > 6 ? r.x + 3 : r.x;
        int iy = r.height > 6 ? r.y + 3 : r.y;
        int iw = r.width  > 6 ? r.width  - 6 : r.width;
        int ih = r.height > 6 ? r.height - 6 : r.height;
        return new int[]{
                (int) ((ox + cx)             * dsx),
                (int) ((oy + cy)             * dsy),
                (int) ((ox + r.x)            * dsx),
                (int) ((oy + r.y)            * dsy),
                (int) ((ox + r.x + r.width)  * dsx),
                (int) ((oy + r.y + r.height) * dsy),
                (int) ((ox + ix)             * dsx),
                (int) ((oy + iy)             * dsy),
                (int) ((ox + ix + iw)        * dsx),
                (int) ((oy + iy + ih)        * dsy)
        };
    }

    // Find the first widget child holding any of these item ids. Scans the
    // usual item containers: inventory, bank inventory, bank items.
    private static final int[][] BF_ITEM_CONTAINERS = {
            { 149, 0 }, { 15, 3 }, { 12, 13 }, { 467, 0 }, { 12, 12 }
    };

    // v2.66: BF_ITEM_CONTAINERS with a role attached, so a hit can say WHERE
    // it was found. Third field: 1 = bank, 0 = inventory.
    private static final int[][] IB_CONTAINERS = {
            { 149, 0, 0 },   // inventory
            { 467, 0, 0 },   // inventory, alternate interface
            { 15,  3, 0 },   // the bank's own inventory panel
            { 12, 13, 1 },   // bank items
            { 12, 12, 1 }
    };

    // v2.66: ONE pass over every item container, done once per caller rather
    // than once per filter entry -- an open bank has hundreds of children and
    // this runs on the client thread every tick.
    //
    // Returns rows of { itemId, Rectangle, where }, in container order.
    //
    // THE INTERSECTION TEST IS THE POINT. A bank child scrolled out of view
    // is NOT hidden and its bounds are NOT empty -- they are simply somewhere
    // else, and on a tall bank that can be off over the game world. Emitting
    // those bounds hands the caller a click that walks the player instead of
    // withdrawing. So the child must overlap its own container to count.
    private List<Object[]> ibVisibleItems()
    {
        List<Object[]> out = new ArrayList<>();
        try
        {
            for (int[] c : IB_CONTAINERS)
            {
                Widget cont = client.getWidget(c[0], c[1]);
                if (cont == null || cont.isHidden()) continue;

                Rectangle cb = null;
                try { cb = cont.getBounds(); } catch (Throwable ignored) { }

                Widget[] kids = cont.getDynamicChildren();
                if (kids == null) continue;

                for (Widget kid : kids)
                {
                    if (kid == null || kid.isHidden()) continue;
                    int id;
                    try { id = kid.getItemId(); } catch (Throwable t) { continue; }
                    if (id <= 0) continue;

                    Rectangle r = kid.getBounds();
                    if (r == null || r.width <= 0 || r.height <= 0) continue;
                    if (cb != null && cb.width > 0 && cb.height > 0 && !cb.intersects(r))
                        continue;   // scrolled out of its own container

                    out.add(new Object[]{ id, r, c[2] == 1 ? "bank" : "inventory" });
                }
            }
        }
        catch (Throwable ignored) { }
        return out;
    }

    private Rectangle findItemWidget(int[] ids)
    {
        if (ids == null || ids.length == 0) return null;
        for (Object[] row : ibVisibleItems())
            for (int id : ids)
                if (((Integer) row[0]) == id) return (Rectangle) row[1];
        return null;
    }

    // -----------------------------------------------------------------------
    // Carried items (v2.66).
    //
    // Counts come from the ItemContainer and are therefore honest regardless
    // of what the bank interface is showing. The click box comes from the
    // widget and is only present when the item is genuinely on screen. See
    // the 2.66 changelog note for why those two must not be merged.
    // -----------------------------------------------------------------------
    private void appendItemBoxes(StringBuilder sb, boolean canvasOk,
                                 int ox, int oy, double dsx, double dsy)
    {
        List<EntityFilter> fs = new ArrayList<>();
        try { fs = parseEntityFilter(esBoxes); } catch (Throwable ignored) { }
        if (fs.isEmpty()) { sb.append("ib_count=0\n"); return; }

        ItemContainer inv = null, bank = null, worn = null;
        try { inv  = client.getItemContainer(InventoryID.INV);  } catch (Throwable ignored) { }
        try { bank = client.getItemContainer(InventoryID.BANK); } catch (Throwable ignored) { }
        try { worn = client.getItemContainer(InventoryID.WORN); } catch (Throwable ignored) { }

        // The client keeps the bank container populated after the bank has
        // been opened once, so a bank count alone cannot tell "scrolled out
        // of view" from "nowhere near a bank". Same test appendBank uses.
        boolean bankOpen = false;
        try
        {
            Widget bw = client.getWidget(12, 0);
            bankOpen = bw != null && !bw.isHidden();
        }
        catch (Throwable ignored) { }
        sb.append("ib_bank_open=").append(bankOpen).append("\n");
        // 2.69: without this, bank_qty=0 means both "the bank holds none of
        // these" and "the bank has never been opened, so I have no idea".
        // Acting on the first when it is really the second wastes a trip.
        sb.append("ib_bank_known=").append(bank != null).append("\n");

        List<Object[]> vis = ibVisibleItems();
        Map<Integer, String> nameOf = new HashMap<>();

        List<Object[]> rows  = new ArrayList<>();
        List<String>   taken = new ArrayList<>();
        for (int i = 0; i < fs.size(); i++)
        {
            EntityFilter f = fs.get(i);
            String label = f.label.isEmpty() ? Integer.toString(rows.size()) : f.label;
            // A duplicate label would overwrite the first entry's keys. They
            // are already reported in entity_set_conflicts; drop it here so
            // the output never carries the same key twice.
            if (taken.contains(label)) continue;
            taken.add(label);

            // What are we looking for: an id, or a name?
            String want = f.id >= 0 ? safeItemName(f.id).toLowerCase() : f.name;
            boolean wild = "*".equals(want);

            // Everything on screen this entry matches, in container order.
            List<Object[]> hits = new ArrayList<>();
            for (Object[] v : vis)
            {
                int vid = (Integer) v[0];
                boolean hit;
                if (f.id >= 0) hit = f.id == vid;
                else
                {
                    String nm = nameOf.get(vid);
                    if (nm == null) { nm = safeItemName(vid).toLowerCase(); nameOf.put(vid, nm); }
                    hit = !nm.isEmpty() && (wild || nm.equals(want));
                }
                if (hit) hits.add(v);
            }

            int n = f.count <= 1 ? 1 : f.count;
            for (int r = 0; r < n; r++)
            {
                Object[] hit = r < hits.size() ? hits.get(r) : null;
                String   key = n > 1 ? label + "_" + r : label;

                int    foundId = hit != null ? (Integer) hit[0] : (f.id >= 0 ? f.id : -1);
                String where   = "none";
                int[]  box     = null;
                String state;

                // A wildcard row counts the item it actually landed on;
                // a named row counts by its own name, so notes and charges
                // of the same item still add up.
                String forCount = wild
                        ? (foundId >= 0 ? safeItemName(foundId).toLowerCase() : null)
                        : want;

                int invQty  = ibCount(inv,  f, forCount, false);
                int bankQty = ibCount(bank, f, forCount, false);
                int wornQty = ibCount(worn, f, forCount, false);
                boolean ph  = ibCount(bank, f, forCount, true) > 0;

                // 2.69: ordered by what the caller would have to DO about it.
                // Every branch that knows the item exists also resolves its
                // real id, so id and name are meaningful even with no box.
                if (hit != null)
                {
                    where = (String) hit[2];
                    box   = boundsBox((Rectangle) hit[1], canvasOk, ox, oy, dsx, dsy);
                    state = box != null ? "ok" : "no_canvas";
                }
                else if (invQty > 0)
                {
                    // In the inventory but no widget: the tab is not showing.
                    // That is "open the inventory", not "you do not have it".
                    where   = "inventory";
                    state   = "not_visible";
                    foundId = ibFindId(inv, f, forCount);
                }
                else if (wornQty > 0)
                {
                    where   = "equipped";
                    state   = "equipped";
                    foundId = ibFindId(worn, f, forCount);
                }
                else if (bankQty > 0)
                {
                    // Provably present, just not on screen. Never call this
                    // missing - that reading costs a pointless withdraw.
                    // scrolled_out means "open the right tab or scroll";
                    // bank_closed means "this is a remembered count, go to a
                    // bank". Conflating them would have the caller scrolling
                    // an interface that is not on screen.
                    where   = "bank";
                    state   = bankOpen ? "scrolled_out" : "bank_closed";
                    foundId = ibFindId(bank, f, forCount);
                }
                else state = "not_found";

                String nm = foundId >= 0 ? safeItemName(foundId) : "";
                if (nm.isEmpty() && want != null && !wild) nm = want;

                rows.add(new Object[]{ key, foundId, nm, where, state, box,
                        invQty, bankQty, wornQty, ph });
            }
        }

        sb.append("ib_count=").append(rows.size()).append("\n");
        StringBuilder names = new StringBuilder();
        for (Object[] r : rows)
        {
            String k = "ib_" + r[0] + "_";
            if (names.length() > 0) names.append(",");
            names.append(r[0]);
            sb.append(k).append("id=").append(r[1]).append("\n");
            sb.append(k).append("name=").append(r[2]).append("\n");
            sb.append(k).append("where=").append(r[3]).append("\n");
            sb.append(k).append("state=").append(r[4]).append("\n");
            sb.append(k).append("visible=").append(r[5] != null).append("\n");
            sb.append(k).append("inv_qty=").append(r[6]).append("\n");
            sb.append(k).append("bank_qty=").append(r[7]).append("\n");
            sb.append(k).append("worn=").append(((Integer) r[8]) > 0).append("\n");
            sb.append(k).append("bank_placeholder=").append(r[9]).append("\n");
            appendBox(sb, k, (int[]) r[5]);
        }
        sb.append("ib_names=").append(names).append("\n");
    }

    // 2.69: the id of the first real item in this container matching the
    // entry, or -1. Lets an item that has no widget on screen still be
    // identified, which is the difference between "worn=true" and knowing
    // WHAT is worn.
    private int ibFindId(ItemContainer c, EntityFilter f, String wantName)
    {
        if (c == null) return -1;
        try
        {
            for (Item it : c.getItems())
            {
                if (it == null || it.getId() <= 0 || it.getQuantity() <= 0) continue;
                if (isBankPlaceholder(it.getId())) continue;
                if (f.id >= 0)
                {
                    if (f.id == it.getId()) return it.getId();
                    continue;
                }
                if (wantName == null) continue;
                String nm = safeItemName(it.getId()).toLowerCase();
                if (!nm.isEmpty() && (wantName.equals("*") || nm.equals(wantName)))
                    return it.getId();
            }
        }
        catch (Throwable ignored) { }
        return -1;
    }

    // Counts one filter entry against a container. Placeholders are excluded
    // from the count (2.63) but findable on their own (2.64), because a
    // placeholder proves the name is real and the bank slot is reserved.
    private int ibCount(ItemContainer c, EntityFilter f, String wantName,
                        boolean placeholdersOnly)
    {
        if (c == null) return 0;
        int total = 0;
        try
        {
            for (Item it : c.getItems())
            {
                if (it == null || it.getId() <= 0 || it.getQuantity() <= 0) continue;
                boolean ph = isBankPlaceholder(it.getId());
                if (ph != placeholdersOnly) continue;

                boolean hit;
                if (f.id >= 0 && !ph)
                {
                    hit = f.id == it.getId();
                }
                else if (wantName == null)
                {
                    hit = false;
                }
                else
                {
                    String nm = safeItemName(it.getId()).toLowerCase();
                    hit = !nm.isEmpty() && nm.equals(wantName);
                }
                if (hit) total += placeholdersOnly ? 1 : it.getQuantity();
            }
        }
        catch (Throwable ignored) { }
        return total;
    }

    // -----------------------------------------------------------------------
    // Vitals (V2.43).
    // -----------------------------------------------------------------------
    private void appendVitals(StringBuilder sb)
    {
        int hp = -1, hpMax = -1, pray = -1, prayMax = -1;
        try { hp      = client.getBoostedSkillLevel(Skill.HITPOINTS); } catch (Throwable ignored) { }
        try { hpMax   = client.getRealSkillLevel(Skill.HITPOINTS);    } catch (Throwable ignored) { }
        try { pray    = client.getBoostedSkillLevel(Skill.PRAYER);    } catch (Throwable ignored) { }
        try { prayMax = client.getRealSkillLevel(Skill.PRAYER);       } catch (Throwable ignored) { }

        sb.append("vit_hp=").append(hp).append("\n");
        sb.append("vit_hp_max=").append(hpMax).append("\n");
        sb.append("vit_prayer=").append(pray).append("\n");
        sb.append("vit_prayer_max=").append(prayMax).append("\n");

        // Run energy scale changed between client versions: newer reports
        // 0-10000, older 0-100. Emit the raw value and derive the percent
        // from whichever scale is actually in use.
        int rawEnergy = -1;
        try { rawEnergy = client.getEnergy(); } catch (Throwable ignored) { }
        int runPct = rawEnergy < 0 ? -1 : (rawEnergy > 100 ? rawEnergy / 100 : rawEnergy);
        sb.append("vit_run_raw=").append(rawEnergy).append("\n");
        sb.append("vit_run_percent=").append(runPct).append("\n");

        // VarPlayer 300 holds special attack energy as PERCENT x10.
        int specRaw = -1;
        try { specRaw = client.getVarpValue(300); } catch (Throwable ignored) { }
        sb.append("vit_spec_raw=").append(specRaw).append("\n");
        sb.append("vit_spec_percent=").append(specRaw < 0 ? -1 : specRaw / 10).append("\n");

        boolean specOn = false;
        try { specOn = client.getVarpValue(301) == 1; } catch (Throwable ignored) { }
        sb.append("vit_spec_enabled=").append(specOn).append("\n");

        int runOn = -1;
        try { runOn = client.getVarpValue(173); } catch (Throwable ignored) { }
        sb.append("vit_run_enabled=").append(runOn == 1).append("\n");
    }

    // -----------------------------------------------------------------------
    // Widget coordinates (V2.43).  label=group:child[:index]
    //
    // Generic on purpose. Widget ids move between RuneLite versions, so a
    // hardcoded list of orbs would rot silently. Capture the ids you need
    // with RuneLite's Widget Inspector (Developer Tools) and put them here.
    // -----------------------------------------------------------------------
    private void parseWidgets(String spec)
    {
        if (spec == null) spec = "";
        if (spec.equals(wgSpecRaw)) return;
        wgSpecRaw = spec;
        wgNames.clear();
        wgSpecs.clear();

        StringBuilder rejected = new StringBuilder();
        int rejectedCount = 0;
        boolean truncated = false;

        for (String tok : spec.split("[,;\r\n]+"))
        {
            tok = tok.trim();
            if (tok.isEmpty()) continue;
            try
            {
                int eq = tok.indexOf('=');
                if (eq <= 0)
                {
                    if (rejected.length() > 0) rejected.append(", ");
                    rejected.append(tok);
                    rejectedCount++;
                    continue;
                }
                String name = sanitiseKey(tok.substring(0, eq).trim());
                // A DUPLICATE LABEL IS DROPPED, NOT MERGED - the same trap
                // the entity-set filters have. Say so: the second entry
                // otherwise matches nothing forever while looking configured.
                if (name.isEmpty() || wgNames.contains(name))
                {
                    if (rejected.length() > 0) rejected.append(", ");
                    rejected.append(tok).append(name.isEmpty() ? " (no usable label)" : " (duplicate label)");
                    rejectedCount++;
                    continue;
                }

                // 2.80: ACCEPT THE DOT AS WELL AS THE COLON.
                //
                // RuneLite's Widget Inspector - the only place these ids can
                // be read from - displays them as "160.38". The setting here
                // documented "160:38", and until now anything else fell out
                // of split(":") with length 1 and was dropped with no error.
                // Josh's live config held "spec=160.38" and the client log
                // read "parsed 0 widget(s): []" on every startup from
                // 2026-08-10 to 2026-08-26: the feature was configured,
                // reported nothing, and never once said why.
                //
                // A setting whose only correct spelling is not the one its
                // own source tool prints is a trap, not a format. Both are
                // read now, and a token that still cannot be parsed is
                // NAMED in the log rather than silently skipped.
                // 2.81: an optional "@<pct>" CLICK INSET, e.g. "164.34@80".
                // Some targets must not be clicked at their own edge - the
                // logout X is a glyph inside a border, "Click here to logout"
                // is a line of text with dead space either side. The inset
                // keeps <pct>% of the rectangle about its CENTRE: it shrinks
                // the target, it never moves it. Absent means 100.
                String idPart = tok.substring(eq + 1).trim();
                int inset = 100;
                int at = idPart.indexOf('@');
                if (at >= 0)
                {
                    try
                    {
                        inset = Integer.parseInt(idPart.substring(at + 1).trim());
                    }
                    catch (Exception e) { inset = -1; }
                    idPart = idPart.substring(0, at).trim();
                    if (inset < 1 || inset > 100)
                    {
                        // A nonsense inset is refused outright rather than
                        // clamped. Clamping 800 to 100 would click the whole
                        // widget while the setting still reads 800, which
                        // looks like the inset is being ignored - and it is.
                        if (rejected.length() > 0) rejected.append(", ");
                        rejected.append(tok).append(" (inset must be 1-100)");
                        rejectedCount++;
                        continue;
                    }
                }
                // 2.82: "|" separates FALLBACKS, tried in order.
                //   inv1=149.0.0|15.3.0|467.0.0
                // The first one with a real rectangle wins, and the feed
                // says which it was in wg_<name>_resolved_by - so "it moved"
                // and "the bank is open instead" stay distinguishable.
                // "spec" is already this method's parameter - the whole setting
                // string. This one is the single entry being read out of it.
                WidgetSpec ws = new WidgetSpec();
                ws.inset = inset;
                boolean bad = false;
                for (String one : idPart.split("\\|"))
                {
                    one = one.trim();
                    if (one.isEmpty()) continue;
                    String[] p = one.split("[:.]");
                    if (p.length < 2) { bad = true; break; }
                    int g = Integer.parseInt(p[0].trim());
                    int c = Integer.parseInt(p[1].trim());
                    int i = p.length >= 3 && !p[2].trim().isEmpty()
                            ? Integer.parseInt(p[2].trim()) : -1;
                    ws.chain.add(new int[]{ g, c, i });
                }
                if (bad || ws.chain.isEmpty())
                {
                    if (rejected.length() > 0) rejected.append(", ");
                    rejected.append(tok);
                    rejectedCount++;
                    continue;
                }
                wgNames.add(name);
                wgSpecs.add(ws);
            }
            catch (Exception ignored)
            {
                if (rejected.length() > 0) rejected.append(", ");
                rejected.append(tok);
                rejectedCount++;
            }
            // 2.80: was 24, which the suite outgrew the moment a real list
            // was written - the inventory alone is 28 children and Josh's
            // first pass is 50. The cap is a runaway stop, not a budget:
            // a widget costs one getWidget + getBounds a tick. What it
            // really costs is ~16 lines of state feed each, so a list this
            // long is a deliberate choice, not an accident.
            if (wgNames.size() >= 128)
            {
                truncated = true;
                break;
            }
        }
        // Never just a count. A list that parsed 24 of 50 and a list that
        // was written with 24 entries print the same number, and they are
        // completely different problems.
        log.info("GEVisualAid {} parsed {} widget(s): {}",
                PLUGIN_OUTPUT_VERSION, wgNames.size(), wgNames);
        if (rejected.length() > 0)
            log.warn("GEVisualAid {} DROPPED {} unparseable widget entr{}: {}",
                    PLUGIN_OUTPUT_VERSION, rejectedCount,
                    rejectedCount == 1 ? "y" : "ies", rejected);
        if (truncated)
            log.warn("GEVisualAid {} widget list hit the {} cap - later entries were ignored",
                    PLUGIN_OUTPUT_VERSION, 128);
    }

    private void appendWidgets(StringBuilder sb, boolean canvasOk,
                               int ox, int oy, double dsx, double dsy)
    {
        // 2.83: the MERGED list - the always-on box plus every enabled
        // set - not config.widgetList() on its own. rebuildEntitySets has
        // already run this tick, in the same scene build.
        try { parseWidgets(esWidgets); } catch (Throwable ignored) { }

        StringBuilder names = new StringBuilder();
        for (int i = 0; i < wgNames.size(); i++)
        {
            if (names.length() > 0) names.append(",");
            names.append(wgNames.get(i));
        }
        sb.append("wg_count=").append(wgNames.size()).append("\n");
        sb.append("wg_names=").append(names).append("\n");
        // 2.83: which sets contributed. A widget that vanished because its
        // set was switched off looks exactly like one whose id has moved,
        // unless the active sets are on the page beside it.
        sb.append("wg_sets_active=").append(esActive).append("\n");

        StringBuilder rep = new StringBuilder();
        rep.append("WIDGET COORDINATES - where every configured id resolves right now")
           .append(System.lineSeparator());
        rep.append("plugin ").append(PLUGIN_OUTPUT_VERSION)
           .append("   sets ").append(esActive.isEmpty() ? "none" : esActive)
           .append("   widgets ").append(wgNames.size())
           .append("   read ").append(new java.text.SimpleDateFormat("HH:mm:ss").format(new java.util.Date()))
           .append(System.lineSeparator());
        // 2.108c: was "the point to click", which told every reader of this
        // page to do the one thing the suite must never do. The centre is a
        // REFERENCE; the rect beside it is what you click inside.
        rep.append("CLICK is the rect CENTRE after any inset - a reference, NOT a click point.")
           .append(System.lineSeparator());
        rep.append("Randomise inside the RECT. A pixel-perfect centre click is a signature.")
           .append(System.lineSeparator());
        rep.append("--------------------------------------------------------------------------")
           .append(System.lineSeparator());
        int okCount = 0;

        for (int i = 0; i < wgNames.size(); i++)
        {
            WidgetSpec spec = wgSpecs.get(i);
            String k  = "wg_" + wgNames.get(i) + "_";

            String  state  = "not_found";
            boolean hidden = true;
            String  text   = "";
            Rectangle r    = null;
            int sprite = -1, opacity = -1, itemId = -1, itemQty = -1;
            int[] id = spec.chain.get(0);   // reported if nothing resolves
            int usedLink = -1;              // -1 means NOTHING in the chain resolved
            boolean first = true;

            // Walk the chain and keep the FIRST link that actually has a
            // rectangle. A link that is merely present but hidden, or present
            // with no bounds, is not an answer - that is the whole reason
            // there is a chain. Its state is remembered though, so a chain
            // that resolves nothing still reports the most informative
            // reason rather than a flat "not_found".
            for (int link = 0; link < spec.chain.size(); link++)
            {
                int[] cand = spec.chain.get(link);
                String  cState  = "not_found";
                boolean cHidden = true;
                String  cText   = "";
                Rectangle cr    = null;
                int cSprite = -1, cOpacity = -1, cItemId = -1, cItemQty = -1;
                try
                {
                    Widget w = client.getWidget(cand[0], cand[1]);
                    if (w != null && cand[2] >= 0)
                    {
                        Widget[] kids = w.getDynamicChildren();
                        if (kids != null && cand[2] < kids.length) w = kids[cand[2]];
                        else w = w.getChild(cand[2]);
                    }
                    if (w != null)
                    {
                        cHidden = w.isHidden();
                        try { cText = w.getText() == null ? "" : w.getText().replace("\n", " "); }
                        catch (Throwable ignored) { }
                        // V2.44: state, not just geometry. Each guarded on its
                        // own so one missing accessor cannot lose the rest.
                        try { cSprite  = w.getSpriteId();      } catch (Throwable ignored) { }
                        try { cOpacity = w.getOpacity();       } catch (Throwable ignored) { }
                        try { cItemId  = w.getItemId();        } catch (Throwable ignored) { }
                        try { cItemQty = w.getItemQuantity();  } catch (Throwable ignored) { }
                        cr = w.getBounds();
                        cState = cHidden ? "hidden" : (cr == null ? "no_bounds" : "ok");
                    }
                }
                catch (Throwable ignored) { cState = "error"; }

                boolean usable = "ok".equals(cState) && cr != null
                        && cr.width > 0 && cr.height > 0;

                // Two separate questions, kept separate:
                //
                //   usable  - this link IS the answer. Take it and stop.
                //   better  - nothing has answered yet, and this link at
                //             least explains itself better than what we are
                //             holding. "hidden" tells you the bank is shut;
                //             "not_found" tells you nothing at all, so
                //             anything outranks it.
                //
                // Conflating the two is what made the first version of this
                // unreadable, and an unreadable rule is one nobody can check.
                boolean better = !"not_found".equals(cState)
                        && "not_found".equals(state);

                if (usable || better || first)
                {
                    state = cState; hidden = cHidden; text = cText; r = cr;
                    sprite = cSprite; opacity = cOpacity;
                    itemId = cItemId; itemQty = cItemQty;
                    id = cand;
                }
                first = false;

                if (usable)
                {
                    usedLink = link;
                    break;
                }
            }

            sb.append(k).append("group=").append(id[0]).append("\n");
            sb.append(k).append("child=").append(id[1]).append("\n");
            sb.append(k).append("index=").append(id[2]).append("\n");
            sb.append(k).append("state=").append(state).append("\n");
            sb.append(k).append("hidden=").append(hidden).append("\n");
            sb.append(k).append("text=").append(text).append("\n");
            sb.append(k).append("sprite=").append(sprite).append("\n");
            sb.append(k).append("opacity=").append(opacity).append("\n");
            sb.append(k).append("item_id=").append(itemId).append("\n");
            sb.append(k).append("item_qty=").append(itemQty).append("\n");

            boolean ok = "ok".equals(state) && r != null && canvasOk
                    && r.width > 0 && r.height > 0;
            if (ok) okCount++;

            int x1 = ok ? (int) ((ox + r.x)            * dsx) : -1;
            int y1 = ok ? (int) ((oy + r.y)            * dsy) : -1;
            int x2 = ok ? (int) ((ox + r.x + r.width)  * dsx) : -1;
            int y2 = ok ? (int) ((oy + r.y + r.height) * dsy) : -1;

            // 2.81: THE POINT A SCRIPT SHOULD ACTUALLY CLICK, after the
            // entry's inset. Published separately from screen_x/screen_y,
            // which stay the raw centre so nothing already reading them
            // changes meaning underneath it. With no inset the two agree.
            int cx = -1, cy = -1;
            if (ok)
            {
                int ix1 = x1, iy1 = y1, ix2 = x2, iy2 = y2;
                int pct = spec.inset;
                if (pct >= 1 && pct < 100)
                {
                    int w = x2 - x1, h = y2 - y1;
                    int dx = (w - w * pct / 100) / 2;
                    int dy = (h - h * pct / 100) / 2;
                    // A rectangle too small to inset survives whole. A 1px
                    // target is worse than a slightly generous one.
                    if (w - 2 * dx >= 2) { ix1 += dx; ix2 -= dx; }
                    if (h - 2 * dy >= 2) { iy1 += dy; iy2 -= dy; }
                }
                cx = (ix1 + ix2) / 2;
                cy = (iy1 + iy2) / 2;
            }

            sb.append(k).append("visible=").append(ok).append("\n");
            sb.append(k).append("chain=").append(spec.describe()).append("\n");
            sb.append(k).append("chain_len=").append(spec.chain.size()).append("\n");
            // Which link answered. With one id this is always 0 and says
            // nothing; with a chain it is the difference between "the bank
            // is open" and "the id moved", which look identical otherwise.
            sb.append(k).append("resolved_by=")
              .append(usedLink < 0 ? "" : (id[0] + "." + id[1] + (id[2] >= 0 ? "." + id[2] : "")))
              .append("\n");
            sb.append(k).append("resolved_link=").append(usedLink).append("\n");
            sb.append(k).append("inset=").append(spec.inset).append("\n");
            sb.append(k).append("click_x=").append(cx).append("\n");
            sb.append(k).append("click_y=").append(cy).append("\n");
            sb.append(k).append("screen_x=").append(ok ? (int) ((ox + r.x + r.width / 2)  * dsx) : -1).append("\n");
            sb.append(k).append("screen_y=").append(ok ? (int) ((oy + r.y + r.height / 2) * dsy) : -1).append("\n");
            sb.append(k).append("x1=").append(x1).append("\n");
            sb.append(k).append("y1=").append(y1).append("\n");
            sb.append(k).append("x2=").append(x2).append("\n");
            sb.append(k).append("y2=").append(y2).append("\n");

            // A three-way chain is 22 characters and blew the old 14-wide
            // column, which pushed every state out of alignment and made the
            // table unreadable exactly where it matters most. Unresolved
            // chains show the count rather than the whole thing.
            String idCol = usedLink >= 0
                    ? (id[0] + "." + id[1] + (id[2] >= 0 ? "." + id[2] : ""))
                      + (spec.chain.size() > 1 ? " (" + (usedLink + 1) + "/" + spec.chain.size() + ")" : "")
                    : (spec.chain.size() > 1
                        ? spec.chain.get(0)[0] + "." + spec.chain.get(0)[1]
                          + (spec.chain.get(0)[2] >= 0 ? "." + spec.chain.get(0)[2] : "")
                          + " (0/" + spec.chain.size() + ")"
                        : spec.describe());
            rep.append(String.format("%-40s %-16s %-4s ",
                    wgNames.get(i), idCol,
                    spec.inset != 100 ? spec.inset + "%" : ""));
            if (ok)
                rep.append(String.format("CLICK %-11s rect (%d,%d)-(%d,%d)%n",
                        cx + "," + cy, x1, y1, x2, y2));
            else
                rep.append(explainWidgetState(state)).append(System.lineSeparator());
        }

        rep.append("--------------------------------------------------------------------------").append(System.lineSeparator());
        rep.append(okCount).append(" resolved, ").append(wgNames.size() - okCount).append(" did not.")
           .append(System.lineSeparator());
        rep.append("An id can only resolve while its interface is open. Open the bank, the GE,")
           .append(System.lineSeparator())
           .append("the prayer book and the inventory tab, reload, and what is left is a real fault.")
           .append(System.lineSeparator());
        wgReportBlock = rep.toString();
    }

    // Why a widget did not resolve.
    //
    // 2.84 CORRECTS THIS TEXT. It used to read "not_found - the id has
    // moved", which is a diagnosis the plugin cannot actually make. A widget
    // whose interface is not LOADED returns null from getWidget() and lands
    // here exactly as a wrong id does: with the bank shut, 12.47 is null and
    // 12.47-typed-wrong is null, and nothing distinguishes them from here.
    // Josh read "the id has moved" against four ids that were all correct.
    //
    // The honest form names both causes and the one action that separates
    // them - open the interface and look again. A widget that is merely
    // HIDDEN is different and worth keeping distinct: its interface IS
    // loaded, so the id is definitely right.
    private String explainWidgetState(String state)
    {
        switch (state == null ? "" : state)
        {
            case "not_found": return "not loaded - its interface is closed, OR the id is wrong."
                                   + " Open that interface and look again";
            case "hidden":    return "hidden - loaded but not drawn, so the id is right";
            case "no_bounds": return "found but has no usable rectangle";
            case "error":     return "the plugin threw reading it";
            default:          return state;
        }
    }

    // -----------------------------------------------------------------------
    // Rooftop Agility Improved integration (V2.43).
    //
    // That plugin knows the real course sequence, including branches and
    // level gates, and which obstacle is a "stop" because a Mark of grace is
    // still waiting behind it. Everything here is a public method except the
    // coursesManager field itself.
    // -----------------------------------------------------------------------
    // 2.75: the plugin instance survives a stop/start but its
    // coursesManager does not. Re-read it, and if it has been replaced,
    // re-derive the method handles from the new one - they come off the
    // manager's class, which could in principle differ after a reload.
    //
    // Anything unexpected leaves the existing link alone: a failed
    // refresh must never be worse than not refreshing.
    private void refreshRooftopManager()
    {
        try
        {
            if (rtPlugin == null) return;
            java.lang.reflect.Field f = rtPlugin.getClass().getDeclaredField("coursesManager");
            f.setAccessible(true);
            Object live = f.get(rtPlugin);
            if (live == null || live == rtManager) return;

            rtManager    = live;
            Class<?> cm  = live.getClass();
            rtGetCourse  = cm.getMethod("getCourse");
            rtGetMarks   = cm.getMethod("getMarksOfGraces");
            rtIsStopping = cm.getMethod("isStoppingObstacle", int.class);
            log.info("GEVisualAid: Rooftop coursesManager was replaced - relinked");
        }
        catch (Throwable ignored) { }
    }

    private boolean linkRooftops()
    {
        if (rtManager != null && rtGetCourse != null) return true;
        if (rtLinkTried && rtManager == null) return false;
        rtLinkTried = true;

        try
        {
            for (Plugin p : pluginManager.getPlugins())
            {
                if (p == null) continue;
                if (!"TicTac7xRooftopsPlugin".equals(p.getClass().getSimpleName())) continue;
                rtPlugin = p;
                break;
            }
            if (rtPlugin == null)
            {
                log.info("GEVisualAid: Rooftop Agility Improved not installed");
                return false;
            }

            java.lang.reflect.Field f = rtPlugin.getClass().getDeclaredField("coursesManager");
            f.setAccessible(true);
            rtManager = f.get(rtPlugin);
            if (rtManager == null) { rtLinkTried = false; return false; }   // not started yet

            Class<?> cm = rtManager.getClass();
            rtGetCourse  = cm.getMethod("getCourse");
            rtGetMarks   = cm.getMethod("getMarksOfGraces");
            rtIsStopping = cm.getMethod("isStoppingObstacle", int.class);

            ClassLoader cl = rtPlugin.getClass().getClassLoader();
            Class<?> co = cl.loadClass("tictac7x.rooftops.course.Course");
            rtNextObs   = co.getMethod("getNextObstacles");
            rtCurObs    = co.getMethod("getCurrentObstacle");
            rtDoing     = co.getMethod("isDoingObstacle");
            rtCourseId  = co.getField("id");
            rtCourseObs = co.getField("obstacles");

            Class<?> ob = cl.loadClass("tictac7x.rooftops.course.Obstacle");
            rtObsId   = ob.getField("id");
            rtObsLocs = ob.getField("locations");
            rtObsMin  = ob.getField("minLevel");
            rtObsMax  = ob.getField("maxLevel");
            rtObsTile = ob.getMethod("getTileObject");

            log.info("GEVisualAid: linked to Rooftop Agility Improved");
            return true;
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid Rooftops link failed: {}", t.getMessage());
            rtManager = null;
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private void appendRooftops(StringBuilder sb, WorldView wv, WorldPoint playerLoc,
                                int playerYaw, boolean canvasOk,
                                int ox, int oy, double dsx, double dsy, Rectangle clip,
                                List<Object[]> agObs)
    {
        // 2.75: RE-READ coursesManager EVERY TIME. Josh restarted Rooftop
        // (by hand, and later through /plugin), the overlays came back,
        // and rooftop_course stayed empty forever.
        //
        // Cause: startUp() builds a NEW coursesManager, and we cached the
        // old one at link time. RuneLite keeps the same Plugin object
        // across a stop/start, so nothing here looked broken - we simply
        // kept asking an object nobody was updating any more. A cached
        // handle that outlives what it points at, which is the same
        // shape as the entity-set cache and the bank placeholders.
        //
        // The field read is one reflective get per tick. The classes and
        // methods below it are stable and stay cached.
        refreshRooftopManager();

        boolean linked = false;
        try { linked = (rtManager != null && rtGetCourse != null) || linkRooftops(); }
        catch (Throwable ignored) { }

        sb.append("rooftop_plugin_found=").append(linked).append("\n");
        if (!linked)
        {
            sb.append("rooftop_course=\nrooftop_obstacle_count=0\nrooftop_next_count=0\n");
            return;
        }

        try
        {
            Object opt = rtGetCourse.invoke(rtManager);
            Object course = optValue(opt);
            if (course == null)
            {
                sb.append("rooftop_course=\nrooftop_obstacle_count=0\nrooftop_next_count=0\n");
                return;
            }

            sb.append("rooftop_course=").append(rtCourseId.get(course)).append("\n");
            sb.append("rooftop_doing_obstacle=").append(rtDoing.invoke(course)).append("\n");

            Object cur = optValue(rtCurObs.invoke(course));
            sb.append("rooftop_current_id=")
              .append(cur == null ? -1 : rtObsId.getInt(cur)).append("\n");

            // Which ids are "next" — a list, because some courses branch.
            List<Object> next = new ArrayList<>();
            Object nextOpt = optValue(rtNextObs.invoke(course));
            if (nextOpt instanceof List) next.addAll((List<Object>) nextOpt);

            int level = -1;
            try { level = client.getBoostedSkillLevel(Skill.AGILITY); } catch (Throwable ignored) { }

            sb.append("rooftop_next_count=").append(next.size()).append("\n");
            for (int i = 0; i < next.size() && i < 4; i++)
                emitRooftopObstacle(sb, "rooftop_next_" + i + "_", next.get(i), true,
                        wv, playerLoc, playerYaw, canvasOk, ox, oy, dsx, dsy, clip, level, agObs);

            // Every obstacle on the course, in course order.
            Object arr = rtCourseObs.get(course);
            int n = arr == null ? 0 : java.lang.reflect.Array.getLength(arr);
            sb.append("rooftop_obstacle_count=").append(n).append("\n");
            for (int i = 0; i < n && i < 20; i++)
            {
                Object o = java.lang.reflect.Array.get(arr, i);
                boolean isNext = false;
                for (int j = 0; j < next.size(); j++)
                    if (rtObsId.getInt(next.get(j)) == rtObsId.getInt(o)) { isNext = true; break; }
                emitRooftopObstacle(sb, "rooftop_obstacle_" + i + "_", o, isNext,
                        wv, playerLoc, playerYaw, canvasOk, ox, oy, dsx, dsy, clip, level, agObs);
            }

            // Marks of grace the plugin is tracking.
            Object marks = rtGetMarks.invoke(rtManager);
            List<WorldPoint> mpts = new ArrayList<>();
            if (marks instanceof List)
                for (Object t : (List<?>) marks)
                    if (t instanceof Tile)
                    {
                        WorldPoint w = ((Tile) t).getWorldLocation();
                        if (w != null) mpts.add(w);
                    }
            if (playerLoc != null)
            {
                final WorldPoint me = playerLoc;
                mpts.sort((a, b) -> Integer.compare(chebyshev(me, a), chebyshev(me, b)));
            }
            sb.append("rooftop_mark_count=").append(mpts.size()).append("\n");
            for (int i = 0; i < mpts.size() && i < 6; i++)
            {
                WorldPoint w = mpts.get(i);
                String k = "rooftop_mark_" + i + "_";
                String state = "offscreen";
                int[]  box   = null;
                try
                {
                    Object[] rt = resolveTile(wv, w.getX(), w.getY(), w.getPlane(),
                            canvasOk, ox, oy, dsx, dsy, clip);
                    state = (String) rt[0];
                    box   = (int[])  rt[1];
                }
                catch (Throwable ignored) { state = "error"; }
                Object[] bear = playerLoc != null
                        ? bearingTo(playerLoc, w.getX(), w.getY(), playerYaw)
                        : new Object[]{ -1, -1, -999, "UNKNOWN" };
                sb.append(k).append("world_x=").append(w.getX()).append("\n");
                sb.append(k).append("world_y=").append(w.getY()).append("\n");
                sb.append(k).append("plane=").append(w.getPlane()).append("\n");
                sb.append(k).append("dist_tiles=").append(bear[0]).append("\n");
                sb.append(k).append("state=").append(state).append("\n");
                sb.append(k).append("visible=").append(box != null).append("\n");
                appendBox(sb, k, box);
                sb.append(k).append("direction=").append(bear[3]).append("\n");
            }
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid rooftops read error: {}", t.getMessage());
            sb.append("rooftop_obstacle_count=0\nrooftop_next_count=0\n");
        }
    }

    private void emitRooftopObstacle(StringBuilder sb, String k, Object obs, boolean isNext,
                                     WorldView wv, WorldPoint playerLoc, int playerYaw,
                                     boolean canvasOk, int ox, int oy,
                                     double dsx, double dsy, Rectangle clip, int level,
                                     List<Object[]> agObs)
    {
        try
        {
            int id = rtObsId.getInt(obs);

            // "Stop" means do not use this yet — a Mark of grace is still on
            // the ground behind it and using this obstacle would skip it.
            boolean stop = false;
            try { stop = Boolean.TRUE.equals(rtIsStopping.invoke(rtManager, id)); }
            catch (Throwable ignored) { }

            // Level gating, so an obstacle you cannot use is not offered.
            boolean gated = false;
            try
            {
                Object mn = optValue(rtObsMin.get(obs));
                Object mx = optValue(rtObsMax.get(obs));
                if (mn instanceof Integer && level >= 0 && level < (Integer) mn) gated = true;
                if (mx instanceof Integer && level >= 0 && level > (Integer) mx) gated = true;
            }
            catch (Throwable ignored) { }
            // V2.59 — keep ALL the obstacle's locations, not just the
            // first. Read from the Rooftop source: an Obstacle carries a
            // list of world points, and several are multi-tile - the
            // Pollnivneach gap 14944 is {3359,2996},{3360,2996},
            // {3361,2996}. Resolving only locations.get(0) meant that if
            // that one corner happened to be off screen or behind
            // scenery the whole obstacle reported offscreen while two
            // perfectly good tiles of it sat in plain view.
            WorldPoint w = null;
            List<WorldPoint> wAll = new ArrayList<>();
            try
            {
                Object locs = rtObsLocs.get(obs);
                if (locs instanceof List)
                {
                    for (Object p : (List<?>) locs)
                        if (p instanceof WorldPoint) wAll.add((WorldPoint) p);
                }
            }
            catch (Throwable ignored) { }
            // Nearest location is the one to report distance and bearing
            // against - it is the part of the obstacle being walked to.
            if (!wAll.isEmpty())
            {
                w = wAll.get(0);
                if (playerLoc != null)
                    for (WorldPoint c : wAll)
                        if (chebyshev(playerLoc, c) < chebyshev(playerLoc, w)) w = c;
            }

            // V2.61 — WHERE THE CLICK BOX COMES FROM. This is the fix for
            // "it kept clicking the tile I was standing on".
            //
            // Read from the Rooftop source: an Obstacle's `locations` are
            // the tiles the PLAYER STANDS ON to use it, not the obstacle
            // object's own tile - their isNearNextObstacle() checks
            // player.distanceTo(location) <= 1 to decide the obstacle has
            // been started. So resolving `locations` into a click box,
            // which V2.55 introduced and V2.59 made worse by choosing the
            // NEAREST of them, aimed at the ground under the player's
            // feet the moment they were standing on the start tile.
            // Clicking there does nothing at all, forever.
            //
            // Order now: the Rooftop plugin's own TileObject, then the
            // same obstacle ID from RuneLite's Agility plugin list, which
            // is a real scene object with a real clickbox and is what
            // V2.55 should have fallen back to. If neither has it, we
            // report no box and let the caller turn or walk - `locations`
            // is used for distance and bearing ONLY, never to click.
            String state  = "not_loaded";
            String boxSrc = "none";
            int[]  box    = null;
            try
            {
                Object to = optValue(rtObsTile.invoke(obs));
                if (to instanceof TileObject)
                {
                    TileObject t = (TileObject) to;
                    Shape shape = null;
                    try { shape = t.getClickbox(); } catch (Throwable ignored) { }
                    if (shape == null && t instanceof GameObject)
                        try { shape = ((GameObject) t).getConvexHull(); } catch (Throwable ignored) { }
                    box = shapeBox(shape, canvasOk, ox, oy, dsx, dsy, clip);
                    if (box != null) { state = "ok"; boxSrc = "rooftop_object"; }
                    else state = "offscreen";
                }

                if (box == null && agObs != null)
                {
                    for (Object[] r : agObs)
                    {
                        if (!(r[1] instanceof TileObject)) continue;
                        TileObject t = (TileObject) r[1];
                        if (t.getId() != id) continue;
                        Shape shape = null;
                        try { shape = t.getClickbox(); } catch (Throwable ignored) { }
                        if (shape == null && t instanceof GameObject)
                            try { shape = ((GameObject) t).getConvexHull(); } catch (Throwable ignored) { }
                        int[] b2 = shapeBox(shape, canvasOk, ox, oy, dsx, dsy, clip);
                        if (b2 != null)
                        {
                            box    = b2;
                            state  = "ok_agility";
                            boxSrc = "agility_plugin";
                            break;
                        }
                    }
                }
                // V2.62 — last resort: the AGILITY PLUGIN object's own
                // world tile. Standing one tile from the Pollnivneach
                // basket the caller reported "cannot find it" and span
                // the camera, because neither clickbox resolved and
                // V2.61 had removed every tile fallback on purpose. That
                // purge was right about `locations` - those are the
                // tiles the PLAYER stands on - but wrong to take this
                // one with it: r[2] is the OBSTACLE's own position, read
                // off a real scene object. Aiming at the tile an
                // obstacle occupies is sound; aiming at the tile you are
                // standing on never was.
                if (box == null && agObs != null)
                {
                    for (Object[] r : agObs)
                    {
                        if (!(r[1] instanceof TileObject)) continue;
                        if (((TileObject) r[1]).getId() != id) continue;
                        if (!(r[2] instanceof WorldPoint)) continue;
                        WorldPoint ow = (WorldPoint) r[2];
                        Object[] rt = resolveTile(wv, ow.getX(), ow.getY(), ow.getPlane(),
                                canvasOk, ox, oy, dsx, dsy, clip);
                        if (rt[1] != null)
                        {
                            box    = (int[]) rt[1];
                            state  = "ok_agility_tile";
                            boxSrc = "agility_tile";
                            break;
                        }
                        if ("not_loaded".equals(state)) state = (String) rt[0];
                    }
                }
            }
            catch (Throwable ignored) { state = "error"; }

            Object[] bear = (playerLoc != null && w != null)
                    ? bearingTo(playerLoc, w.getX(), w.getY(), playerYaw)
                    : new Object[]{ -1, -1, -999, "UNKNOWN" };

            sb.append(k).append("id=").append(id).append("\n");
            sb.append(k).append("is_next=").append(isNext).append("\n");
            sb.append(k).append("stop=").append(stop).append("\n");
            sb.append(k).append("level_locked=").append(gated).append("\n");
            sb.append(k).append("world_x=").append(w == null ? -1 : w.getX()).append("\n");
            sb.append(k).append("world_y=").append(w == null ? -1 : w.getY()).append("\n");
            sb.append(k).append("plane=").append(w == null ? -1 : w.getPlane()).append("\n");
            sb.append(k).append("dist_tiles=").append(bear[0]).append("\n");
            sb.append(k).append("state=").append(state).append("\n");
            sb.append(k).append("box_source=").append(boxSrc).append("\n");
            sb.append(k).append("visible=").append(box != null).append("\n");
            appendBox(sb, k, box);
            sb.append(k).append("rel_bearing_deg=").append(bear[2]).append("\n");
            sb.append(k).append("direction=").append(bear[3]).append("\n");
        }
        catch (Throwable ignored) { }
    }

    // Optional.get() without importing their Optional flavour, and null-safe.
    private Object optValue(Object opt)
    {
        try
        {
            if (opt == null) return null;
            if (!(opt instanceof java.util.Optional)) return opt;
            java.util.Optional<?> o = (java.util.Optional<?>) opt;
            return o.isPresent() ? o.get() : null;
        }
        catch (Throwable t) { return null; }
    }

    // GET /agility?reset=1   or   /agility?next=3
    private void handleAgilityRequest(HttpExchange ex)
    {
        String reply;
        try
        {
            String q = ex.getRequestURI().getRawQuery();
            Map<String, String> p = new HashMap<>();
            if (q != null)
                for (String kv : q.split("&"))
                {
                    int e = kv.indexOf('=');
                    if (e > 0) p.put(kv.substring(0, e).toLowerCase(), kv.substring(e + 1));
                }

            if (p.containsKey("reset")) { pendingAgStep = 0; reply = "progress reset to 0"; }
            else if (p.containsKey("next"))
            {
                int n = Integer.parseInt(p.get("next").trim());
                pendingAgStep = Math.max(0, n);
                reply = "progress set to " + Math.max(0, n);
            }
            else reply = "usage: /agility?reset=1  or  /agility?next=3";
        }
        catch (Throwable t) { reply = "err " + t.getMessage(); }

        try
        {
            byte[] out = reply.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
            ex.sendResponseHeaders(200, out.length);
            ex.getResponseBody().write(out);
            ex.getResponseBody().close();
        }
        catch (Throwable ignored) { }
    }

    // Parse the ordered course list: x:y[:plane], comma or newline separated.
    private void parseAgilityCourse(String spec)
    {
        if (spec == null) spec = "";
        if (spec.equals(agCourseRaw)) return;
        agCourseRaw = spec;
        agCourse.clear();
        agProgress = 0;

        for (String tok : spec.split("[,;\r\n]+"))
        {
            tok = tok.trim();
            if (tok.isEmpty()) continue;
            try
            {
                String[] p = tok.split(":");
                if (p.length < 2) continue;
                int x  = Integer.parseInt(p[0].trim());
                int y  = Integer.parseInt(p[1].trim());
                int pl = p.length >= 3 && !p[2].trim().isEmpty()
                        ? Integer.parseInt(p[2].trim()) : -1;
                agCourse.add(new int[]{ x, y, pl });
            }
            catch (Exception ignored) { }
            if (agCourse.size() >= 24) break;
        }
        log.info("GEVisualAid v2.41 parsed {} agility step(s)", agCourse.size());
    }

    // Emits agility_step_N_* for every configured step, tracks progression,
    // and mirrors the chosen step as agility_next_*.
    private void appendAgilityCourse(StringBuilder sb, WorldView wv, WorldPoint playerLoc,
                                     int playerYaw, int scenePlane, boolean canvasOk,
                                     int ox, int oy, double dsx, double dsy, Rectangle clip,
                                     List<Object[]> liveObstacles)
    {
        try { parseAgilityCourse(config.agilityCourseOrder()); }
        catch (Throwable ignored) { }

        sb.append("agility_step_count=").append(agCourse.size()).append("\n");
        if (agCourse.isEmpty())
        {
            sb.append("agility_next_index=-1\nagility_progress_index=-1\n");
            return;
        }

        int tol = anchorTolerance();

        // Resolve every configured step: prefer a live highlighted obstacle
        // at that position, fall back to the bare tile.
        String[] states = new String[agCourse.size()];
        int[][]  boxes  = new int[agCourse.size()][];
        int[]    dists  = new int[agCourse.size()];

        for (int i = 0; i < agCourse.size(); i++)
        {
            int[] c  = agCourse.get(i);
            int   pl = c[2] < 0 ? (scenePlane < 0 ? 0 : scenePlane) : c[2];
            dists[i] = playerLoc == null ? Integer.MAX_VALUE
                     : Math.max(Math.abs(c[0] - playerLoc.getX()),
                                Math.abs(c[1] - playerLoc.getY()));

            TileObject live = null;
            for (int j = 0; j < liveObstacles.size(); j++)
            {
                WorldPoint w = (WorldPoint) liveObstacles.get(j)[2];
                if (Math.abs(w.getX() - c[0]) <= tol && Math.abs(w.getY() - c[1]) <= tol)
                { live = (TileObject) liveObstacles.get(j)[1]; break; }
            }

            String state = "not_found";
            int[]  box   = null;
            if (live != null)
            {
                Shape shape = null;
                try { shape = live.getClickbox(); } catch (Throwable ignored) { }
                if (shape == null && live instanceof GameObject)
                    try { shape = ((GameObject) live).getConvexHull(); } catch (Throwable ignored) { }
                box = shapeBox(shape, canvasOk, ox, oy, dsx, dsy, clip);
                if (box != null) state = "ok";
            }
            if (box == null)
            {
                try
                {
                    Object[] rt = resolveTile(wv, c[0], c[1], pl,
                            canvasOk, ox, oy, dsx, dsy, clip);
                    box   = (int[]) rt[1];
                    state = box != null ? (live != null ? "ok_tile" : "tile_only")
                                        : (String) rt[0];
                }
                catch (Throwable ignored) { state = "error"; }
            }
            states[i] = state;
            boxes[i]  = box;
        }

        // ---- progression ----
        // Nearest RESOLVABLE step decides. One step back is ignored, because
        // that is the obstacle just completed still sitting in view. Two or
        // more back means a fall or a fresh lap, so we follow it.
        int best = -1, bestDist = Integer.MAX_VALUE;
        for (int i = 0; i < agCourse.size(); i++)
        {
            if (boxes[i] == null && !"tile_only".equals(states[i])) continue;
            if (dists[i] < bestDist) { bestDist = dists[i]; best = i; }
        }

        if (best >= 0)
        {
            if (best >= agProgress)            agProgress = best;
            else if (agProgress - best >= 2)   agProgress = best;
            // else: exactly one behind — the completed obstacle. Ignore it.
        }
        if (agProgress >= agCourse.size()) agProgress = 0;   // lap complete

        sb.append("agility_progress_index=").append(agProgress).append("\n");
        sb.append("agility_nearest_index=").append(best).append("\n");

        for (int i = 0; i < agCourse.size(); i++)
        {
            int[] c = agCourse.get(i);
            String k = "agility_step_" + i + "_";
            Object[] bear = playerLoc != null
                    ? bearingTo(playerLoc, c[0], c[1], playerYaw)
                    : new Object[]{ -1, -1, -999, "UNKNOWN" };

            sb.append(k).append("world_x=").append(c[0]).append("\n");
            sb.append(k).append("world_y=").append(c[1]).append("\n");
            sb.append(k).append("plane=").append(c[2]).append("\n");
            sb.append(k).append("dist_tiles=").append(bear[0]).append("\n");
            sb.append(k).append("state=").append(states[i]).append("\n");
            sb.append(k).append("visible=").append(boxes[i] != null).append("\n");
            appendBox(sb, k, boxes[i]);
            sb.append(k).append("rel_bearing_deg=").append(bear[2]).append("\n");
            sb.append(k).append("direction=").append(bear[3]).append("\n");
        }

        // ---- the recommendation ----
        int n = agProgress;
        sb.append("agility_next_index=").append(n).append("\n");
        int[] c = agCourse.get(n);
        Object[] bear = playerLoc != null
                ? bearingTo(playerLoc, c[0], c[1], playerYaw)
                : new Object[]{ -1, -1, -999, "UNKNOWN" };
        sb.append("agility_next_world_x=").append(c[0]).append("\n");
        sb.append("agility_next_world_y=").append(c[1]).append("\n");
        sb.append("agility_next_plane=").append(c[2]).append("\n");
        sb.append("agility_next_dist_tiles=").append(bear[0]).append("\n");
        sb.append("agility_next_state=").append(states[n]).append("\n");
        sb.append("agility_next_visible=").append(boxes[n] != null).append("\n");
        appendBox(sb, "agility_next_", boxes[n]);
        sb.append("agility_next_rel_bearing_deg=").append(bear[2]).append("\n");
        sb.append("agility_next_direction=").append(bear[3]).append("\n");
    }

    private void appendAgility(StringBuilder sb, WorldView wv, WorldPoint playerLoc,
                               int playerYaw, int scenePlane, boolean canvasOk,
                               int ox, int oy, double dsx, double dsy, Rectangle clip)
    {
        boolean linked = false;
        try { linked = (agPlugin != null && agObstacles != null) || linkAgility(); }
        catch (Throwable ignored) { }

        sb.append("agility_plugin_found=").append(linked).append("\n");
        if (!linked)
        {
            sb.append("agility_obstacle_count=0\nagility_mark_count=0\n");
            sb.append("agility_step_count=0\nagility_next_index=-1\n");
            sb.append("agility_progress_index=-1\n");
            return;
        }

        // ---- lap / level info ----
        int level = -1, laps = -1, lapsHr = -1;
        try { if (agLevel != null) level = (Integer) agLevel.invoke(agPlugin); }
        catch (Throwable ignored) { }
        try
        {
            if (agSession != null)
            {
                Object s = agSession.invoke(agPlugin);
                if (s != null)
                {
                    try { laps = (Integer) s.getClass().getMethod("getTotalLaps").invoke(s); }
                    catch (Throwable ignored) { }
                    try { lapsHr = (Integer) s.getClass().getMethod("getLapsPerHour").invoke(s); }
                    catch (Throwable ignored) { }
                }
            }
        }
        catch (Throwable ignored) { }
        sb.append("agility_level=").append(level).append("\n");
        sb.append("agility_laps=").append(laps).append("\n");
        sb.append("agility_laps_per_hour=").append(lapsHr).append("\n");

        // ---- obstacles ----
        List<Object[]> obs = new ArrayList<>();
        try
        {
            Object m = agObstacles.invoke(agPlugin);
            if (m instanceof Map)
            {
                for (Object e : ((Map<?, ?>) m).entrySet())
                {
                    Map.Entry<?, ?> en = (Map.Entry<?, ?>) e;
                    if (!(en.getKey() instanceof TileObject)) continue;
                    TileObject to = (TileObject) en.getKey();

                    WorldPoint w = to.getWorldLocation();
                    if (w == null) continue;
                    int dist = playerLoc == null ? -1 : chebyshev(playerLoc, w);

                    String shortcut = "";
                    try
                    {
                        if (agShortcut != null && en.getValue() != null)
                        {
                            Object sc = agShortcut.invoke(en.getValue());
                            if (sc != null) shortcut = sc.toString();
                        }
                    }
                    catch (Throwable ignored) { }

                    boolean trap = agTrapIds != null && agTrapIds.contains(to.getId());
                    obs.add(new Object[]{ dist, to, w, shortcut, trap });
                }
            }
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid agility obstacle read error: {}", t.getMessage());
        }

        obs.sort((a, b) -> Integer.compare((Integer) a[0], (Integer) b[0]));
        // V2.58 — was 8. A rooftop course has nine obstacles or more, and
        // this list is sorted NEAREST FIRST, so the cap dropped precisely the
        // one being walked towards. The caller then reported the next step as
        // "not in view" and stalled with the obstacle in plain sight. The
        // source is the Agility plugin's own scene map, so this is bounded by
        // the course, not by a search radius.
        while (obs.size() > 24) obs.remove(obs.size() - 1);

        sb.append("agility_obstacle_count=").append(obs.size()).append("\n");
        for (int i = 0; i < obs.size(); i++)
        {
            Object[]   r  = obs.get(i);
            TileObject to = (TileObject) r[1];
            WorldPoint w  = (WorldPoint) r[2];
            String k = "agility_obstacle_" + i + "_";

            String state = "offscreen";
            int[]  box   = null;
            try
            {
                Shape shape = null;
                try { shape = to.getClickbox(); } catch (Throwable ignored) { }
                if (shape == null && to instanceof GameObject)
                    try { shape = ((GameObject) to).getConvexHull(); } catch (Throwable ignored) { }

                box = shapeBox(shape, canvasOk, ox, oy, dsx, dsy, clip);
                if (box != null) state = "ok";
                else
                {
                    Object[] rt = resolveTile(wv, w.getX(), w.getY(), w.getPlane(),
                            canvasOk, ox, oy, dsx, dsy, clip);
                    box   = (int[]) rt[1];
                    state = box != null ? "ok_tile" : (String) rt[0];
                }
            }
            catch (Throwable ignored) { state = "error"; }

            Object[] bear = playerLoc != null
                    ? bearingTo(playerLoc, w.getX(), w.getY(), playerYaw)
                    : new Object[]{ -1, -1, -999, "UNKNOWN" };

            String[] info = objectInfo(to.getId());
            sb.append(k).append("id=").append(to.getId()).append("\n");
            sb.append(k).append("name=").append(info[0]).append("\n");
            sb.append(k).append("actions=").append(info[1]).append("\n");
            sb.append(k).append("trap=").append(r[4]).append("\n");
            sb.append(k).append("shortcut=").append(r[3]).append("\n");
            sb.append(k).append("world_x=").append(w.getX()).append("\n");
            sb.append(k).append("world_y=").append(w.getY()).append("\n");
            sb.append(k).append("plane=").append(w.getPlane()).append("\n");
            sb.append(k).append("dist_tiles=").append(r[0]).append("\n");
            sb.append(k).append("state=").append(state).append("\n");
            sb.append(k).append("visible=").append(box != null).append("\n");
            appendBox(sb, k, box);
            sb.append(k).append("rel_bearing_deg=").append(bear[2]).append("\n");
            sb.append(k).append("direction=").append(bear[3]).append("\n");
        }

        // ---- Rooftop Agility Improved (V2.43) ----
        appendRooftops(sb, wv, playerLoc, playerYaw, canvasOk, ox, oy, dsx, dsy, clip, obs);

        // ---- ordered course (V2.41) ----
        appendAgilityCourse(sb, wv, playerLoc, playerYaw, scenePlane,
                canvasOk, ox, oy, dsx, dsy, clip, obs);

        // ---- marks of grace ----
        // V2.56: obs is handed over so each mark can name the obstacle it
        // sits beside. The stick gets null - there is nothing to say.
        appendAgilityTiles(sb, "agility_mark", agMarks, wv, playerLoc, playerYaw,
                canvasOk, ox, oy, dsx, dsy, clip, true, obs);

        // ---- werewolf stick ----
        appendAgilityTiles(sb, "agility_stick", agStick, wv, playerLoc, playerYaw,
                canvasOk, ox, oy, dsx, dsy, clip, false, null);
    }

    // Shared emitter for the plugin's Tile lists — marks of grace (a List)
    // and the Werewolf stick (a single Tile). Both resolve as tile click
    // boxes, nearest first.
    private void appendAgilityTiles(StringBuilder sb, String prefix,
                                    java.lang.reflect.Method getter,
                                    WorldView wv, WorldPoint playerLoc, int playerYaw,
                                    boolean canvasOk, int ox, int oy,
                                    double dsx, double dsy, Rectangle clip,
                                    boolean isList, List<Object[]> obs)
    {
        List<WorldPoint> pts = new ArrayList<>();
        try
        {
            if (getter != null)
            {
                Object v = getter.invoke(agPlugin);
                if (isList && v instanceof List)
                {
                    for (Object o : (List<?>) v)
                        if (o instanceof Tile)
                        {
                            WorldPoint w = ((Tile) o).getWorldLocation();
                            if (w != null) pts.add(w);
                        }
                }
                else if (!isList && v instanceof Tile)
                {
                    WorldPoint w = ((Tile) v).getWorldLocation();
                    if (w != null) pts.add(w);
                }
            }
        }
        catch (Throwable ignored) { }

        if (playerLoc != null)
        {
            final WorldPoint me = playerLoc;
            pts.sort((a, b) -> Integer.compare(chebyshev(me, a), chebyshev(me, b)));
        }
        while (pts.size() > 8) pts.remove(pts.size() - 1);

        sb.append(prefix).append("_count=").append(pts.size()).append("\n");
        for (int i = 0; i < pts.size(); i++)
        {
            WorldPoint w = pts.get(i);
            String k = prefix + "_" + i + "_";

            String state = "offscreen";
            int[]  box   = null;
            try
            {
                // 2.76: lifted. A mark of grace is an ITEM lying on the tile,
                // and at Pollnivneach one of them sits on a table.
                Object[] rt = resolveTile(wv, w.getX(), w.getY(), w.getPlane(),
                        canvasOk, ox, oy, dsx, dsy, clip, true);
                state = (String) rt[0];
                box   = (int[])  rt[1];
            }
            catch (Throwable ignored) { state = "error"; }

            Object[] bear = playerLoc != null
                    ? bearingTo(playerLoc, w.getX(), w.getY(), playerYaw)
                    : new Object[]{ -1, -1, -999, "UNKNOWN" };

            sb.append(k).append("world_x=").append(w.getX()).append("\n");
            sb.append(k).append("world_y=").append(w.getY()).append("\n");
            sb.append(k).append("plane=").append(w.getPlane()).append("\n");
            sb.append(k).append("dist_tiles=").append(bear[0]).append("\n");
            sb.append(k).append("state=").append(state).append("\n");
            sb.append(k).append("visible=").append(box != null).append("\n");
            appendBox(sb, k, box);
            sb.append(k).append("rel_bearing_deg=").append(bear[2]).append("\n");
            sb.append(k).append("direction=").append(bear[3]).append("\n");

            // V2.56: which obstacle is this mark beside? Answers "is this
            // one on my roof or the next roof" without the caller having
            // to cross-reference two tables by hand.
            //
            // Matched against agility_obstacle_*, NOT the Rooftop feed:
            // these entries carry a real WorldPoint, while the Rooftop
            // ones derive theirs from locations.get(0) and are the feed
            // that reports not_loaded in the field.
            //
            // PLANE IS PART OF THE MATCH. chebyshev is 2D, so without it
            // a mark on a roof binds to whatever sits directly below it -
            // which is exactly the "two roofs away" case this is for.
            //
            // The id is the durable half of the answer. The slot number
            // is a DISTANCE RANK that reshuffles as you move, so it is
            // emitted for reading, not for identity; callers wanting a
            // course position should map the id through their own order.
            if (obs != null)
            {
                int nearSlot = -1;
                int nearDist = Integer.MAX_VALUE;
                int nearId   = -1;
                for (int j = 0; j < obs.size(); j++)
                {
                    try
                    {
                        WorldPoint ow = (WorldPoint) obs.get(j)[2];
                        if (ow == null || ow.getPlane() != w.getPlane()) continue;
                        int od = chebyshev(w, ow);
                        if (od < nearDist)
                        {
                            nearDist = od;
                            nearSlot = j;
                            nearId   = ((TileObject) obs.get(j)[1]).getId();
                        }
                    }
                    catch (Throwable ignored) { }
                }
                sb.append(k).append("near_obstacle_slot=").append(nearSlot).append("\n");
                sb.append(k).append("near_obstacle_id=").append(nearId).append("\n");
                sb.append(k).append("near_obstacle_dist=")
                  .append(nearSlot < 0 ? -1 : nearDist).append("\n");
            }
        }
    }

    // -----------------------------------------------------------------------
    // Player activity (V2.38). Client thread only.
    //
    // Tracks when the animation last CHANGED and when a non-idle animation
    // was last seen. Those two timestamps are what turn a raw animation id
    // into something actionable without knowing which skill it belongs to.
    // -----------------------------------------------------------------------
    private void updatePlayerActivity()
    {
        try
        {
            if (client.getLocalPlayer() == null) return;
            long now = System.currentTimeMillis();

            int anim = -1;
            try { anim = client.getLocalPlayer().getAnimation(); } catch (Throwable ignored) { }

            if (anim != actAnimation)
            {
                actAnimation     = anim;
                actAnimChangedMs = now;
            }
            if (anim != -1)
            {
                actLastAnimation = anim;
                actLastNonIdleMs = now;
            }

            WorldPoint here = client.getLocalPlayer().getWorldLocation();
            actMoved = (here != null && actLastLoc != null && !here.equals(actLastLoc));
            if (here != null) actLastLoc = here;
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid player activity error: {}", t.getMessage());
        }
    }

    private void resetPlayerActivity()
    {
        actAnimation     = -1;
        actAnimChangedMs = 0;
        actLastAnimation = -1;
        actLastNonIdleMs = 0;
        actLastLoc       = null;
        actMoved         = false;
    }

    private void appendPlayerActivity(StringBuilder sb)
    {
        long now = System.currentTimeMillis();

        int pose = -1, idlePose = -1;
        try { pose     = client.getLocalPlayer().getPoseAnimation(); }     catch (Throwable ignored) { }
        try { idlePose = client.getLocalPlayer().getIdlePoseAnimation(); } catch (Throwable ignored) { }

        sb.append("player_act_animation=").append(actAnimation).append("\n");
        sb.append("player_act_last_animation=").append(actLastAnimation).append("\n");
        sb.append("player_act_busy=").append(actAnimation != -1).append("\n");
        sb.append("player_act_anim_seconds=")
          .append(actAnimChangedMs == 0 ? -1 : (now - actAnimChangedMs) / 1000.0).append("\n");
        sb.append("player_act_idle_seconds=")
          .append(actLastNonIdleMs == 0 ? -1 : (now - actLastNonIdleMs) / 1000.0).append("\n");

        sb.append("player_act_pose=").append(pose).append("\n");
        sb.append("player_act_idle_pose=").append(idlePose).append("\n");
        // Two independent movement signals: the pose differing from the idle
        // pose, and the tile actually changing. Either alone can lie for a
        // tick, so both are emitted.
        sb.append("player_act_pose_moving=")
          .append(pose != -1 && idlePose != -1 && pose != idlePose).append("\n");
        sb.append("player_act_tile_moved=").append(actMoved).append("\n");

        // What the player is interacting with — the target of combat, or the
        // NPC being talked to. Null for scenery, which the client does not
        // report as an interaction.
        String  tName = "";
        int     tIdx  = -1;
        boolean tNpc  = false;
        boolean inter = false;
        try
        {
            Object t = client.getLocalPlayer().getInteracting();
            if (t != null)
            {
                inter = true;
                if (t instanceof NPC)
                {
                    tNpc = true;
                    NPC n = (NPC) t;
                    tName = n.getName() == null ? "" : n.getName();
                    tIdx  = safeNpcIndex(n);
                }
                else if (t instanceof Actor)
                {
                    Object nm = ((Actor) t).getName();
                    tName = nm == null ? "" : nm.toString();
                }
            }
        }
        catch (Throwable ignored) { }

        sb.append("player_act_interacting=").append(inter).append("\n");
        sb.append("player_act_target_name=").append(tName).append("\n");
        sb.append("player_act_target_index=").append(tIdx).append("\n");
        sb.append("player_act_target_is_npc=").append(tNpc).append("\n");
    }

    // -----------------------------------------------------------------------
    // World hopping (V2.37).  GET /hop?world=100
    //
    // HTTP thread: validate and queue only.
    // -----------------------------------------------------------------------
    private void handleHopRequest(HttpExchange ex)
    {
        String reply;
        try
        {
            String q = ex.getRequestURI().getRawQuery();
            int world = -1;
            if (q != null)
                for (String kv : q.split("&"))
                {
                    int e = kv.indexOf('=');
                    if (e > 0 && kv.substring(0, e).trim().equalsIgnoreCase("world"))
                        world = Integer.parseInt(urlDecode(kv.substring(e + 1)).trim());
                }

            if (world <= 0) reply = "usage: /hop?world=100";
            else            { pendingHopWorld = world; reply = "queued hop to " + world; }
        }
        catch (Throwable t) { reply = "err " + t.getMessage(); }

        try
        {
            byte[] out = reply.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
            ex.sendResponseHeaders(200, out.length);
            ex.getResponseBody().write(out);
            ex.getResponseBody().close();
        }
        catch (Throwable ignored) { }
    }

    // 2.72: exact name wins; otherwise a substring must match exactly ONE
    // plugin. Two matches is REFUSED rather than guessed - the duplicate
    // filter label taught that lesson, and "restarted the wrong plugin" is
    // a worse outcome than "did nothing and said so".
    private Plugin findPluginByName(String want)
    {
        if (want == null) return null;
        String w = want.trim().toLowerCase();
        if (w.isEmpty()) return null;
        Plugin sub = null;
        int subs = 0;
        for (Plugin p : pluginManager.getPlugins())
        {
            String n = p.getName();
            if (n == null) continue;
            if (n.equalsIgnoreCase(want.trim())) return p;
            if (n.toLowerCase().contains(w)) { sub = p; subs++; }
        }
        return subs == 1 ? sub : null;
    }

    // Client thread. Both states are published because they DISAGREE in
    // exactly the case this endpoint exists for: enabled in the config but
    // not actually running, which is what "never seems to load" looks like
    // from the outside.
    private void refreshPluginListSnapshot()
    {
        try
        {
            java.util.List<String> names = new java.util.ArrayList<>();
            for (Plugin p : pluginManager.getPlugins())
            {
                String n = p.getName();
                if (n == null || n.trim().isEmpty()) continue;
                names.add(n
                        + "|" + (pluginManager.isPluginEnabled(p) ? "enabled" : "disabled")
                        + "|" + (pluginManager.isPluginActive(p)  ? "active"  : "inactive"));
            }
            java.util.Collections.sort(names);
            StringBuilder sb = new StringBuilder();
            sb.append("plugin_count=").append(names.size()).append("\n");
            for (String n : names) sb.append("plugin=").append(n).append("\n");
            pluginListSnapshot = sb.toString();
        }
        catch (Throwable ignored) { }
    }

    // 2.74: THE SWING EVENT DISPATCH THREAD, and nowhere else.
    //
    // startPlugin and stopPlugin both open with
    //     assert SwingUtilities.isEventDispatchThread();
    // - confirmed with javap against the resolved client-1.12.36.jar, not
    // guessed. RuneLite runs with assertions ON, so calling them from any
    // other thread throws AssertionError. That is what 2.72 did from the
    // client thread and what 2.73 did from its own executor, and it is
    // the "error restart Rooftop Agility Improved: java.lang.AssertionError"
    // in Josh's log.
    //
    // setPluginEnabled has NO such assertion, which is the cruel part: the
    // config flag flipped every time while nothing ever started or
    // stopped. Half a job that reads like a whole one.
    private String onEdt(Runnable r)
    {
        try { SwingUtilities.invokeAndWait(r); return ""; }
        catch (java.lang.reflect.InvocationTargetException e)
        {
            Throwable c = e.getCause() == null ? e : e.getCause();
            return c.toString();
        }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); return "interrupted"; }
        catch (Throwable t) { return t.toString(); }
    }

    // Runs on pluginExec. The two PluginManager calls hop to the EDT; the
    // PAUSE between them deliberately does not, because blocking the EDT
    // for 2.5s would freeze the whole client.
    private void runPluginAction(String want, String act)
    {
        final Plugin p = findPluginByName(want);
        if (p == null)
        {
            // No match AND ambiguous both land here on purpose: either way
            // there is nothing safe to act on. /plugin with no name lists
            // the real names.
            pluginActionStatus = "no_single_match_for " + want;
            log.warn("GEVisualAid /plugin: no single match for '{}'", want);
            return;
        }
        final String nm = p.getName();

        if (act.equals("on") || act.equals("off"))
        {
            final boolean on = act.equals("on");
            String err = onEdt(() ->
            {
                try
                {
                    pluginManager.setPluginEnabled(p, on);
                    if (on) pluginManager.startPlugin(p); else pluginManager.stopPlugin(p);
                }
                catch (Throwable t) { throw new RuntimeException(t); }
            });
            pluginActionStatus = err.isEmpty()
                    ? (on ? "started " : "stopped ") + nm + activeSuffix(nm)
                    : (on ? "start_failed " : "stop_failed ") + nm + ": " + err;
            log.info("GEVisualAid {} {} -> {}", act, nm, pluginActionStatus);
            return;
        }

        // 2.75: whatever we had reflected into this plugin is about to be
        // stale. Dropping the link costs one re-link on the next tick;
        // keeping it costs a feed that never reports again.
        forgetPluginLinks(nm);

        // restart: off, pause, on.
        pluginActionStatus = "restarting " + nm;
        log.info("GEVisualAid restarting plugin {}", nm);

        String e1 = onEdt(() ->
        {
            try { pluginManager.setPluginEnabled(p, false); pluginManager.stopPlugin(p); }
            catch (Throwable t) { throw new RuntimeException(t); }
        });
        if (!e1.isEmpty())
        {
            pluginActionStatus = "restart_stop_failed " + nm + ": " + e1;
            log.warn("GEVisualAid could not stop {}: {}", nm, e1);
            return;
        }

        try { Thread.sleep(2500); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }

        // Resolved again BY NAME: the Plugin instance is not guaranteed to
        // be the same object after a stop.
        final Plugin again = findPluginByName(nm);
        if (again == null)
        {
            pluginActionStatus = "restart_failed_gone " + nm;
            log.warn("GEVisualAid restart: {} vanished after stop", nm);
            return;
        }
        String e2 = onEdt(() ->
        {
            try { pluginManager.setPluginEnabled(again, true); pluginManager.startPlugin(again); }
            catch (Throwable t) { throw new RuntimeException(t); }
        });
        pluginActionStatus = e2.isEmpty()
                ? "restarted " + nm + activeSuffix(nm)
                : "restart_start_failed " + nm + ": " + e2;
        log.info("GEVisualAid restart {} -> {}", nm, pluginActionStatus);
    }

    // 2.75: a plugin we reflect into has been stopped or started, so
    // every handle we hold for it is suspect. Only the links for THAT
    // plugin are dropped - re-linking is cheap, but doing it to
    // everything on every action would be noise.
    private void forgetPluginLinks(String nm)
    {
        if (nm == null) return;
        String n = nm.toLowerCase();
        if (n.contains("rooftop"))
        {
            rtPlugin = null; rtManager = null; rtGetCourse = null;
            rtGetMarks = null; rtIsStopping = null; rtLinkTried = false;
            log.info("GEVisualAid: dropped the Rooftop link ahead of a restart");
        }
        // 2.92: same rule, and Copilot is the one plugin here whose innards we
        // reflect into all day. A restart rebuilds them; onGameTick's gate only
        // notices if suggestionManager itself went null, which it may not.
        if (n.contains("copilot"))
        {
            copilotPlugin = null; suggestionManager = null; accountStatusManager = null;
            suggestionPreferencesManager = null; profitCalculator = null;
            copilotPrefsField = null; copilotPrefsOuterField = null; // 2.140
            copilotPrefsRoute = "not_linked";
            copilotPrefsRetryTicks = 0; copilotPrefsWarned = false;
            // 2.144: the ProfitCalculator route is a cached Field pair on
            // objects the restart is about to rebuild, so it must be dropped
            // here too — a stale Field reads from an orphaned holder and the
            // holds would publish numbers nobody is updating any more.
            copilotProfitHolderField = null; copilotProfitField = null;
            copilotProfitRoute = "not_linked";
            copilotProfitRetryTicks = 0; copilotProfitWarned = false;
            log.info("GEVisualAid: dropped the Copilot links ahead of a restart");
        }
    }

    // 2.73: the outcome, not the intention. "restarted X active" and
    // "restarted X INACTIVE" are different facts and only one of them is
    // worth celebrating.
    private String activeSuffix(String nm)
    {
        try
        {
            Plugin p = findPluginByName(nm);
            if (p == null) return " gone";
            return pluginManager.isPluginActive(p) ? " active" : " INACTIVE";
        }
        catch (Throwable t) { return " unknown"; }
    }

    // One plugin's line, for verifying a restart landed.
    private String pluginStatusLine(String want)
    {
        Plugin p = findPluginByName(want);
        if (p == null) return "match=none\n";
        return "match=" + p.getName()
             + "\nenabled=" + pluginManager.isPluginEnabled(p)
             + "\nactive="  + pluginManager.isPluginActive(p) + "\n";
    }

    // 2.72: /plugin
    //   no name        -> list every plugin with enabled and active state
    //   name + action  -> queue on|off|restart for the client thread
    private void handlePluginRequest(HttpExchange ex)
    {
        StringBuilder reply = new StringBuilder();
        try
        {
            String q = ex.getRequestURI().getRawQuery();
            String name = "", action = "";
            if (q != null)
                for (String kv : q.split("&"))
                {
                    int e = kv.indexOf('=');
                    if (e <= 0) continue;
                    String k = kv.substring(0, e).trim();
                    String v = urlDecode(kv.substring(e + 1)).trim();
                    if (k.equalsIgnoreCase("name"))   name   = v;
                    if (k.equalsIgnoreCase("action")) action = v.toLowerCase();
                }

            reply.append("last_action=").append(pluginActionStatus).append("\n");

            if (name.isEmpty())
            {
                reply.append(pluginListSnapshot);
                reply.append("usage=/plugin?name=<part of the name>&action=on|off|restart\n");
            }
            else if (action.isEmpty())
            {
                // 2.73: a name with NO action is a READ. This is how a
                // caller verifies a restart actually landed, which 2.72
                // gave it no way to do.
                reply.append(pluginStatusLine(name));
            }
            else if (!action.equals("on") && !action.equals("off") && !action.equals("restart"))
            {
                reply.append("usage=/plugin?name=").append(name)
                     .append("&action=on|off|restart\n");
            }
            else if (pluginExec == null)
            {
                reply.append("err=plugin executor not running\n");
            }
            else
            {
                final String fn = name, fa = action;
                pluginActionStatus = "queued " + fa + " " + fn;
                pluginExec.submit(() -> runPluginAction(fn, fa));
                reply.append("queued=").append(action).append(" ").append(name).append("\n");
                reply.append("note=a restart takes about 3s; read /plugin?name=")
                     .append(name).append(" to see whether it came back active\n");
            }
        }
        catch (Throwable t) { reply.append("err ").append(t.getMessage()).append("\n"); }

        try
        {
            byte[] out = reply.toString().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
            ex.sendResponseHeaders(200, out.length);
            ex.getResponseBody().write(out);
            ex.getResponseBody().close();
        }
        catch (Throwable ignored) { }
    }

    // Client thread. Hopping needs the world switcher open before
    // hopToWorld() takes effect, so this opens it and retries for a few
    // ticks. No widget id lookup — the retry is robust across interface
    // changes, which the constants are not.
    private void applyPendingHop()
    {
        int req = pendingHopWorld;
        if (req > 0)
        {
            pendingHopWorld  = -1;
            hopLastRequested = req;
            hopTarget        = null;
            hopTicksLeft     = 0;

            try
            {
                if (req == client.getWorld())
                {
                    hopStatus = "already_there";
                    return;
                }

                WorldResult wr = worldService.getWorlds();
                World w = wr == null ? null : wr.findWorld(req);
                if (w == null) { hopStatus = "unknown_world"; return; }

                net.runelite.api.World rs = client.createWorld();
                rs.setActivity(w.getActivity());
                rs.setAddress(w.getAddress());
                rs.setId(w.getId());
                rs.setPlayerCount(w.getPlayers());
                // 2.107: THE LOCATION IS DELIBERATELY NOT SET, AND THAT IS
                // WHAT MAKES THIS COMPILE ON EVERY CLIENT.
                //
                // RuneLite 1.13.2 pulls http-api 1.2.26, which DELETED
                // World.getLocation(); 1.13.0 and 1.13.1 pull 1.2.25, which
                // still has it. `latest.release` picked 1.13.2 up on its own
                // and the plugin stopped compiling, so RuneLite never
                // started - on every machine, with nothing saying why. The
                // standing hazard in build.gradle, paid out a second time.
                //
                // THERE IS NO CALL THAT WORKS ON BOTH. The int became an enum
                // and only the NEW build can turn it back:
                //   1.2.25  WorldRegion.valueOf(int)      int -> enum, no getId()
                //   1.2.26  WorldRegion.fromLocationId(int) + getId()
                // So reading the region and converting it compiles against
                // 1.2.26 and fails against the pin - which would leave
                // launch.bat's fallback just as dead as the newest client,
                // and the fallback is the only reason a bad release costs one
                // client instead of the whole fleet (the 2.97 ordering rule).
                //
                // NOTHING READS IT BACK. `hopTarget` is passed only to
                // client.hopToWorld(), which connects by id and address; this
                // World object is built here solely to hand to that call, and
                // no feed field carries a world location. The value only ever
                // fed RuneLite's own world-list UI, which this plugin does not
                // use. So dropping it costs nothing observable, where guessing
                // from the enum's ordinal would have invented a region id -
                // the no-lookup-table rule, which is how 2.100 was paid for.
                rs.setTypes(WorldUtil.toWorldTypes(w.getTypes()));

                hopTarget    = rs;
                hopTicksLeft = 12;
                hopStatus    = "hopping";
                client.openWorldHopper();
            }
            catch (Throwable t)
            {
                hopStatus = "error";
                log.warn("GEVisualAid hop request failed: {}", t.getMessage());
            }
            return;
        }

        if (hopTarget == null || hopTicksLeft <= 0) return;

        hopTicksLeft--;
        try
        {
            client.hopToWorld((net.runelite.api.World) hopTarget);
            if (client.getWorld() == hopLastRequested)
            {
                hopTarget = null;
                hopStatus = "done";
            }
        }
        catch (Throwable ignored) { }

        if (hopTicksLeft <= 0 && hopTarget != null)
        {
            hopTarget = null;
            hopStatus = client.getWorld() == hopLastRequested ? "done" : "timeout";
        }
    }

    // -----------------------------------------------------------------------
    // Runite Rocks mirror (V2.37). Everything read through public getters, so
    // no setAccessible and graceful absence if the plugin is not installed.
    // -----------------------------------------------------------------------
    private boolean linkRunite()
    {
        if (spRunite != null && rrWorldMap != null) return true;
        if (runiteLinkTried && spRunite == null) return false;
        runiteLinkTried = true;

        try
        {
            for (Plugin p : pluginManager.getPlugins())
            {
                if (p == null) continue;
                if (!"RuniteRocksPlugin".equals(p.getClass().getSimpleName())) continue;
                spRunite = p;
                break;
            }
            if (spRunite == null)
            {
                log.info("GEVisualAid: Runite Rocks plugin not installed");
                return false;
            }

            rrWorldMap = spRunite.getClass().getMethod("getWorldMap");
            ClassLoader cl = spRunite.getClass().getClassLoader();

            Class<?> trk = cl.loadClass("thestonedturtle.runiterocks.WorldTracker");
            rrTrkWorld = trk.getMethod("getWorld");
            rrTrkRocks = trk.getMethod("getRuniteRocks");

            Class<?> rr = cl.loadClass("thestonedturtle.runiterocks.RuniteRock");
            rrRockAvail   = rr.getMethod("isAvailable");
            rrRockRespawn = rr.getMethod("getRespawnTime");
            rrRockSeen    = rr.getMethod("getLastSeenAt");
            rrRockAcc     = rr.getMethod("hasWitnessedDepletion");
            rrRockRock    = rr.getMethod("getRock");

            Class<?> rk = cl.loadClass("thestonedturtle.runiterocks.Rock");
            rrRockName  = rk.getMethod("getName");
            rrRockLoc   = rk.getMethod("getLocation");
            rrRockPoint = rk.getMethod("getWorldPoint");

            log.info("GEVisualAid: linked to Runite Rocks plugin");
            return true;
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid Runite Rocks link failed: {}", t.getMessage());
            spRunite = null;
            return false;
        }
    }

    private void appendRuniteRocks(StringBuilder sb)
    {
        boolean linked = false;
        try { linked = (spRunite != null && rrWorldMap != null) || linkRunite(); }
        catch (Throwable ignored) { }
        sb.append("runite_plugin_found=").append(linked).append("\n");
        if (!linked) { sb.append("runite_count=0\n"); return; }

        List<Object[]> rows = new ArrayList<>();
        long now = System.currentTimeMillis();
        try
        {
            Object mapObj = rrWorldMap.invoke(spRunite);
            if (!(mapObj instanceof Map)) { sb.append("runite_count=0\n"); return; }

            for (Object entry : ((Map<?, ?>) mapObj).entrySet())
            {
                Map.Entry<?, ?> e = (Map.Entry<?, ?>) entry;
                Object trk = e.getValue();
                if (trk == null) continue;

                int worldId = -1, players = -1;
                try
                {
                    Object w = rrTrkWorld.invoke(trk);
                    if (w instanceof World)
                    {
                        worldId = ((World) w).getId();
                        players = ((World) w).getPlayers();
                    }
                }
                catch (Throwable ignored) { }
                if (worldId <= 0 && e.getKey() instanceof Integer) worldId = (Integer) e.getKey();

                Object rocksObj = rrTrkRocks.invoke(trk);
                if (!(rocksObj instanceof java.util.Collection)) continue;

                for (Object rock : (java.util.Collection<?>) rocksObj)
                {
                    if (rock == null) continue;
                    boolean avail = Boolean.TRUE.equals(rrRockAvail.invoke(rock));
                    boolean acc   = Boolean.TRUE.equals(rrRockAcc.invoke(rock));

                    long respawnIn = -1;
                    try
                    {
                        Object inst = rrRockRespawn.invoke(rock);
                        if (inst instanceof Instant)
                            respawnIn = Math.max(0,
                                    (((Instant) inst).toEpochMilli() - now) / 1000L);
                    }
                    catch (Throwable ignored) { }

                    long seenAgo = -1;
                    try
                    {
                        Object inst = rrRockSeen.invoke(rock);
                        if (inst instanceof Instant)
                            seenAgo = Math.max(0, (now - ((Instant) inst).toEpochMilli()) / 1000L);
                    }
                    catch (Throwable ignored) { }

                    String name = "", loc = "";
                    int rx = -1, ry = -1, rp = -1;
                    try
                    {
                        Object rk = rrRockRock.invoke(rock);
                        if (rk != null)
                        {
                            Object n = rrRockName.invoke(rk);
                            Object l = rrRockLoc.invoke(rk);
                            name = n == null ? "" : n.toString();
                            loc  = l == null ? "" : l.toString();
                            Object wp = rrRockPoint.invoke(rk);
                            if (wp instanceof WorldPoint)
                            {
                                rx = ((WorldPoint) wp).getX();
                                ry = ((WorldPoint) wp).getY();
                                rp = ((WorldPoint) wp).getPlane();
                            }
                        }
                    }
                    catch (Throwable ignored) { }

                    rows.add(new Object[]{ avail, respawnIn, worldId, name, loc,
                            acc, seenAgo, players, rx, ry, rp });
                }
            }
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid runite read error: {}", t.getMessage());
            sb.append("runite_count=0\n");
            return;
        }

        // Most actionable first: available rocks, then soonest respawn.
        rows.sort((a, b) ->
        {
            boolean aa = (Boolean) a[0], ba = (Boolean) b[0];
            if (aa != ba) return aa ? -1 : 1;
            long ar = (Long) a[1], br = (Long) b[1];
            if (ar < 0) ar = Long.MAX_VALUE;
            if (br < 0) br = Long.MAX_VALUE;
            return Long.compare(ar, br);
        });

        int max = 12;
        while (rows.size() > max) rows.remove(rows.size() - 1);

        sb.append("runite_count=").append(rows.size()).append("\n");
        sb.append("runite_best_world=")
          .append(rows.isEmpty() ? -1 : rows.get(0)[2]).append("\n");
        sb.append("runite_best_available=")
          .append(!rows.isEmpty() && Boolean.TRUE.equals(rows.get(0)[0])).append("\n");

        for (int i = 0; i < rows.size(); i++)
        {
            Object[] r = rows.get(i);
            String k = "runite_" + i + "_";
            sb.append(k).append("available=").append(r[0]).append("\n");
            sb.append(k).append("respawn_seconds=").append(r[1]).append("\n");
            sb.append(k).append("world=").append(r[2]).append("\n");
            sb.append(k).append("rock=").append(r[3]).append("\n");
            sb.append(k).append("location=").append(r[4]).append("\n");
            sb.append(k).append("accurate=").append(r[5]).append("\n");
            sb.append(k).append("last_seen_seconds=").append(r[6]).append("\n");
            sb.append(k).append("players=").append(r[7]).append("\n");
            sb.append(k).append("world_x=").append(r[8]).append("\n");
            sb.append(k).append("world_y=").append(r[9]).append("\n");
            sb.append(k).append("plane=").append(r[10]).append("\n");
        }
    }

    // -----------------------------------------------------------------------
    // Remote configuration (V2.36).
    //
    //   GET /filter                      read every supported value
    //   GET /filter?scenery=Coal%20rocks set one or more
    //
    // Runs on an HTTP thread, so it only validates and queues. The actual
    // ConfigManager write happens on the client thread in onGameTick.
    // -----------------------------------------------------------------------

    // ------------------------------------------------------------------
    // 2.81 — /widgets : every configured widget id and where it lands.
    // ------------------------------------------------------------------
    // Josh: "can the widgets be added to the state screen, along with the
    // clickable coordinates so i can test them".
    //
    // They ARE in /state - as wg_<name>_click_x and fifteen sibling lines
    // each. At fifty widgets that is eight hundred lines to scroll, which is
    // not a thing anyone can test against. This is the same data, one line
    // per widget, with the CLICK POINT first because that is the number
    // being tested.
    //
    // It renders wgReportBlock, built on the client thread in appendWidgets.
    // The HTTP thread never reads the client - same rule as everything else
    // that touches widget geometry.
    //
    // Every way of having nothing to show says which one it is. "Off",
    // "logged out", "list is empty" and "the ids do not resolve" produce an
    // identical blank page otherwise, and they are four different repairs.
    private void handleWidgetsRequest(HttpExchange ex)
    {
        StringBuilder reply = new StringBuilder();
        try
        {
            boolean on = false;
            try { on = config.widgetsEnabled(); } catch (Throwable ignored) { }
            // 2.83: the MERGED list. Judging "is anything configured" by the
            // always-on box alone would report an empty list while an enabled
            // set was supplying every id in use.
            String spec = esWidgets;
            boolean online = client.getGameState() == GameState.LOGGED_IN;
            // 2.139: sceneOn is NOT read here any more. 2.137 needed it to tell
            // "no reading yet" from "no reading EVER" — a distinction that only
            // existed because the widget measurement lived inside the scene
            // build. It does not any more, so there is no longer a case where no
            // reading will ever arrive, and asking the scene toggle about it
            // would only produce advice that changes nothing.

            if (!on)
            {
                reply.append("Widget coordinates is switched OFF in the plugin.\n\n")
                     .append("Turn on \"Widget coordinates\" in the GEVisualAid panel, or:\n")
                     .append("  /config?widgetsEnabled=true\n");
            }
            else if (spec == null || spec.trim().isEmpty())
            {
                // 2.137: this can now only mean the BUILT-INS ARE OFF TOO, and
                // it says so. Before 2.137 it was the message a machine with
                // 2029 characters of configured ids got, because the merged
                // string was only built inside the scene build and Scene &
                // Tiles was off - so it blamed the operator for the one thing
                // that was not wrong. The merge is unconditional now.
                reply.append("Widget coordinates is on, but the MERGED widget list is EMPTY.\n\n")
                     .append("With \"Built-in interface widgets\" on, this list can never be\n")
                     .append("empty - high_alch and inv_1..inv_28 alone would fill it. So\n")
                     .append("this means the built-ins are switched off AND nothing is\n")
                     .append("written in the \"Widgets\" box. Either:\n")
                     .append("  /config?widgetBuiltinsEnabled=true\n")
                     .append("or put ids in the \"Widgets\" setting as label=group.child, or\n")
                     .append("label=group.child.index for a bracketed child, or push the\n")
                     .append("whole set from the calibrator with Shift+F12.\n");
            }
            else if (wgNames.isEmpty())
            {
                reply.append("The widget list is set, but NOTHING IN IT PARSED.\n\n")
                     .append("Every entry was rejected. The client log names each one.\n")
                     .append("Ids look like 160.25, or 15.3.0 for what the Widget\n")
                     .append("Inspector shows as D 15.3[0]. An optional @80 sets a\n")
                     .append("click inset.\n\nThe list as stored:\n  ")
                     .append(spec.trim()).append("\n");
            }
            else if (!online)
            {
                reply.append("Not logged in.\n\n")
                     .append("The plugin publishes no widget geometry while logged out -\n")
                     .append("there is no client interface to measure. ")
                     .append(wgNames.size()).append(" id(s) are\n")
                     .append("configured and waiting:\n\n");
                for (int i = 0; i < wgNames.size(); i++)
                    reply.append("  ").append(wgNames.get(i)).append(" = ")
                         .append(wgSpecs.get(i).describe()).append("\n");
            }
            else
            {
                String block = wgReportBlock;
                if (block != null && !block.isEmpty())
                {
                    reply.append(block);
                }
                else
                {
                    // 2.139: THE SCENE BRANCH IS GONE BECAUSE THE DEPENDENCY IS.
                    // 2.137 wrote an honest explanation of a real problem - with
                    // Scene & Tiles off, appendWidgets ran inside the scene build
                    // and no reading was ever taken - and the right fix was to
                    // remove the dependency rather than to document it better.
                    // Widgets are measured in updateWidgetState() now, outside
                    // that gate, so "the scene is off" is no longer a reason for
                    // this page to be empty and must not be offered as one: it
                    // would send the reader to turn on a setting that changes
                    // nothing here.
                    reply.append("Logged in, ").append(wgNames.size())
                         .append(" id(s) configured, but no widget reading has been\n")
                         .append("taken yet. Give it a game tick and reload.\n\n")
                         .append("Since 2.139 the scene toggle is NOT involved - the widget\n")
                         .append("geometry is measured on its own, from onGameTick. So if this\n")
                         .append("does not clear within a few seconds, updateWidgetState() is\n")
                         .append("throwing before it reaches the widgets - check the client log.\n\n")
                         .append("The ids themselves are fine and waiting:\n\n");
                    for (int i = 0; i < wgNames.size(); i++)
                        reply.append("  ").append(wgNames.get(i)).append(" = ")
                             .append(wgSpecs.get(i).describe()).append("\n");
                }
            }
        }
        catch (Throwable t) { reply.append("err ").append(t.getMessage()).append("\n"); }

        try
        {
            byte[] outBytes = reply.toString().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
            ex.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
            ex.sendResponseHeaders(200, outBytes.length);
            ex.getResponseBody().write(outBytes);
        }
        catch (Throwable ignored) { }
        finally { ex.close(); }
    }

    // ------------------------------------------------------------------
    // 2.87 - /motherlode : the mine on one page.
    // ------------------------------------------------------------------
    // Josh, having ticked the setting: "how do i watch the mlm sack count or
    // flow state etc. its not in the skilling state".
    //
    // It never was. The skilling panel renders the families it was written
    // for - scenery, carried items, widgets - and a new plugin family does
    // not appear there by itself. The numbers ARE in /state, as sixty-odd
    // separate mlm_ lines inside tens of kilobytes, which is not a thing
    // anyone can watch a sack fill in. Same reasoning as /widgets and /tick:
    // the data existed and was unusable at the rate its reader needed it.
    //
    // It renders mlmReportBlock, built on the client thread in
    // appendMotherlode. The HTTP thread reads no client state - the rule
    // every geometry block here follows.
    //
    // Every way of having nothing to show says WHICH way it is. Switched
    // off, logged out, no reading yet, and not-in-the-mine are four
    // different repairs and an identical blank page.
    // Reads the log back over HTTP so a run can be copied out of a browser
    // rather than hunted for on disk. Tail-capped: a long run is megabytes,
    // and a browser tab that hangs is the same as no answer.
    private void handleMotherlodeLog(HttpExchange ex, boolean clear)
    {
        StringBuilder reply = new StringBuilder();
        try
        {
            java.io.File f = mlmLogFile();
            if (f == null)
            {
                reply.append("No output folder is set, so there is nowhere to write the\n")
                     .append("log. Set one in the GEVisualAid panel under File Output.\n");
            }
            else if (clear)
            {
                boolean gone = !f.exists() || f.delete();
                mlmLogCapHit = false;
                mlmLogBytes  = 0;
                reply.append(gone ? "Log cleared: " : "COULD NOT CLEAR (file in use?): ")
                     .append(f.getAbsolutePath()).append("\n");
            }
            else if (!f.exists())
            {
                // Four different repairs, one blank page otherwise.
                boolean want = false;
                try { want = config.motherlodeLog(); } catch (Throwable ignored) { }
                reply.append("No log file yet at ").append(f.getAbsolutePath()).append("\n\n")
                     .append(want
                        ? "The run log IS switched on, so either nothing has changed at\n"
                        + "the mine yet, or Motherlode Mine above it is unticked - the\n"
                        + "log only runs inside that block.\n"
                        : "The run log is switched OFF. Tick \"Motherlode run log\" under\n"
                        + "Skilling in the GEVisualAid panel, or:\n\n"
                        + "  /config?motherlodeLog=true\n");
            }
            else
            {
                java.util.List<String> lines =
                        java.nio.file.Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
                int from = Math.max(0, lines.size() - MLM_LOG_TAIL_LINES);
                if (from > 0)
                    reply.append("-- showing the last ").append(MLM_LOG_TAIL_LINES)
                         .append(" of ").append(lines.size())
                         .append(" lines; the whole file is at ")
                         .append(f.getAbsolutePath()).append(" --\n");
                for (int i = from; i < lines.size(); i++)
                    reply.append(lines.get(i)).append("\n");
            }
        }
        catch (Throwable t) { reply.append("err ").append(t.getMessage()).append("\n"); }

        try
        {
            byte[] outBytes = reply.toString().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
            ex.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
            ex.sendResponseHeaders(200, outBytes.length);
            ex.getResponseBody().write(outBytes);
        }
        catch (Throwable ignored) { }
        finally { ex.close(); }
    }

    private void handleMotherlodeRequest(HttpExchange ex)
    {
        StringBuilder reply = new StringBuilder();
        try
        {
            // /motherlode?log and ?log=clear are served from the FILE, not
            // from the client, so they answer while logged out and while the
            // feature is switched off - which is exactly when you want to
            // read back a run that has already finished.
            String q = ex.getRequestURI().getRawQuery();
            if (q != null && (q.equals("log") || q.startsWith("log=")))
            {
                handleMotherlodeLog(ex, q.equals("log=clear"));
                return;
            }

            boolean on = false;
            try { on = config.motherlodeEnabled(); } catch (Throwable ignored) { }
            boolean scene = false;
            try { scene = config.sceneTrackingEnabled(); } catch (Throwable ignored) { }
            boolean online = client.getGameState() == GameState.LOGGED_IN;

            if (!scene)
            {
                // The master gate above it. With Scene & Tiles off, nothing in
                // the scene block runs at all and the Motherlode tick box is
                // ticked and inert - which reads exactly like a broken feature.
                reply.append("Scene & Tiles is switched OFF in the plugin, so the Motherlode\n")
                     .append("block never runs - the tick box above it is ticked and inert.\n\n")
                     .append("  /config?sceneTrackingEnabled=true\n");
            }
            else if (!on)
            {
                reply.append("Motherlode Mine is switched OFF in the plugin.\n\n")
                     .append("Tick \"Motherlode Mine\" under Skilling in the GEVisualAid\n")
                     .append("panel, or:\n\n  /config?motherlodeEnabled=true\n");
            }
            else if (!online)
            {
                reply.append("Not logged in.\n\n")
                     .append("There is no scene to read, so no veins, struts or wheels. The\n")
                     .append("sack varbit is not published while logged out either.\n");
            }
            else
            {
                String block = mlmReportBlock;
                reply.append(block == null || block.isEmpty()
                        ? "Logged in and switched on, but no reading has been taken yet.\n"
                        + "Give it a game tick and reload.\n"
                        : block);
            }
        }
        catch (Throwable t) { reply.append("err ").append(t.getMessage()).append("\n"); }

        try
        {
            byte[] outBytes = reply.toString().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
            ex.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
            ex.sendResponseHeaders(200, outBytes.length);
            ex.getResponseBody().write(outBytes);
        }
        catch (Throwable ignored) { }
        finally { ex.close(); }
    }

    // 2.79 — /config : the WHOLE settings panel, read and write.
    // ------------------------------------------------------------------
    // Josh: "i want two tabs, the skiller settings we have and the plugin
    // settings ... i just want to be able to remotely control the plugin
    // settings, so expose it all."
    //
    // /filter only ever exposed 21 keys plus the ten entity sets - about half
    // the panel - so notifications, overlay colours, the feature toggles and
    // all ten WAYPOINT BUNDLES could not be touched remotely.
    //
    // THIS PUBLISHES ITS OWN PANEL BY REFLECTION. Every field below comes
    // from the @ConfigItem and @ConfigSection annotations that already draw
    // the RuneLite side panel, so the remote copy cannot list a key that does
    // not exist, miss one that does, or disagree about its section, label or
    // description. A hand-written mirror of 178 keys would do all three
    // within a month. The VALUE is read by invoking the config method, not by
    // asking ConfigManager, so an unset key reports its real default rather
    // than null.
    //
    // NOTE ON EXPOSURE, because it is a real trade: this is every setting,
    // including the Discord webhook and Pushover keys, on an endpoint with no
    // authentication. It is still bound to 127.0.0.1 and only reachable
    // through the skilling script's own LAN port, which is the door Josh
    // already opened. He asked for it explicitly and it is his network.
    private void handleConfigRequest(HttpExchange ex)
    {
        StringBuilder reply = new StringBuilder();
        try
        {
            String q = ex.getRequestURI().getRawQuery();

            if (q == null || q.trim().isEmpty())
            {
                reply.append("{\"plugin\":\"").append(PLUGIN_OUTPUT_VERSION).append("\",\"settings\":[");
                boolean first = true;
                for (ConfigRow r : configRows())
                {
                    if (!first) reply.append(",");
                    first = false;
                    reply.append("{\"key\":").append(jsonStr(r.key))
                         .append(",\"name\":").append(jsonStr(r.name))
                         .append(",\"description\":").append(jsonStr(r.description))
                         .append(",\"section\":").append(jsonStr(r.section))
                         .append(",\"position\":").append(r.position)
                         .append(",\"type\":").append(jsonStr(r.type))
                         .append(",\"value\":").append(jsonStr(r.value))
                         .append(",\"options\":").append(jsonStr(r.options))
                         .append("}");
                }
                reply.append("]}");
            }
            else
            {
                Map<String, ConfigRow> byKey = new HashMap<>();
                for (ConfigRow r : configRows())
                    byKey.put(r.key.toLowerCase(), r);

                StringBuilder out = new StringBuilder();
                for (String kv : q.split("&"))
                {
                    int e = kv.indexOf('=');
                    if (e <= 0) continue;
                    String name = urlDecode(kv.substring(0, e)).trim();
                    String val  = urlDecode(kv.substring(e + 1));

                    ConfigRow r = byKey.get(name.toLowerCase());
                    if (r == null)
                    {
                        out.append("unknown key: ").append(name).append("\n");
                        continue;
                    }
                    // Reuse the same normaliser /filter uses, so a boolean or
                    // an int is validated identically whichever door it came
                    // through. Anything else is stored as given - RuneLite
                    // parses enums and colours out of their own strings.
                    String norm = val;
                    if (r.type.equals("boolean") || r.type.equals("int"))
                    {
                        norm = normaliseRemoteValue(r.type.equals("boolean") ? "b" : "i", val);
                        if (norm == null)
                        {
                            out.append("bad value for ").append(r.key)
                               .append(": ").append(val).append("\n");
                            continue;
                        }
                    }
                    synchronized (pendingConfig)
                    {
                        pendingConfig.add(new String[]{ r.key, norm });
                    }
                    out.append("queued ").append(r.key).append("=").append(norm).append("\n");
                }
                // 2.114: DRAIN IT NOW, not on the next game tick.
                //
                // applyPendingConfig() runs from updateSceneState, which runs
                // from onGameTick - and GameTick does not fire while logged
                // out. So a setting written at the LOGIN SCREEN answered
                // "queued" and then sat there until someone logged in, which
                // reads exactly like a write that worked. Found while turning
                // on rune tracking for Josh after his mage session stalled on
                // empty runes: the reply said queued, and /config still read
                // false.
                //
                // ClientThread.invoke runs on the client thread whether or
                // not anyone is logged in - the same reason /item uses it.
                // applyPendingConfig drains under its own lock, so being
                // called from here as well as from the tick is safe.
                try { clientThread.invoke(this::applyPendingConfig); }
                catch (Throwable ignored) { }
                reply.append(out);
            }
        }
        catch (Throwable t) { reply.append("err ").append(t.getMessage()).append("\n"); }

        try
        {
            byte[] outBytes = reply.toString().getBytes(StandardCharsets.UTF_8);
            String ct = (reply.length() > 0 && reply.charAt(0) == '{')
                    ? "application/json; charset=utf-8" : "text/plain; charset=utf-8";
            ex.getResponseHeaders().add("Content-Type", ct);
            ex.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
            ex.sendResponseHeaders(200, outBytes.length);
            ex.getResponseBody().write(outBytes);
        }
        catch (Throwable ignored) { }
        finally { ex.close(); }
    }

    /** One row of the settings panel, as the annotations describe it. */
    private static final class ConfigRow
    {
        String key = "", name = "", description = "", section = "";
        String type = "string", value = "", options = "";
        int position = 0;
    }

    // Walk GEVisualAidConfig's annotations. Sections are declared as String
    // constants carrying @ConfigSection, and an item's `section = xField`
    // resolves to that constant's VALUE - so map value -> display name first,
    // then look each item up by it.
    private java.util.List<ConfigRow> configRows()
    {
        java.util.List<ConfigRow> rows = new java.util.ArrayList<>();
        Map<String, String> sectionNames = new HashMap<>();
        try
        {
            for (java.lang.reflect.Field f : GEVisualAidConfig.class.getDeclaredFields())
            {
                net.runelite.client.config.ConfigSection cs =
                        f.getAnnotation(net.runelite.client.config.ConfigSection.class);
                if (cs == null) continue;
                try { sectionNames.put(String.valueOf(f.get(null)), cs.name()); }
                catch (Throwable ignored) { }
            }
        }
        catch (Throwable ignored) { }

        for (java.lang.reflect.Method m : GEVisualAidConfig.class.getMethods())
        {
            if (m.getParameterCount() != 0) continue;
            net.runelite.client.config.ConfigItem ci =
                    m.getAnnotation(net.runelite.client.config.ConfigItem.class);
            if (ci == null) continue;

            ConfigRow r = new ConfigRow();
            r.key = ci.keyName();
            r.name = ci.name();
            r.description = ci.description();
            r.position = ci.position();
            String sec = ci.section();
            r.section = sectionNames.containsKey(sec) ? sectionNames.get(sec)
                      : (sec == null || sec.isEmpty() ? "General" : sec);

            Class<?> rt = m.getReturnType();
            if (rt == boolean.class || rt == Boolean.class)      r.type = "boolean";
            else if (rt == int.class || rt == Integer.class)     r.type = "int";
            else if (rt == java.awt.Color.class)                 r.type = "color";
            else if (rt.isEnum())
            {
                r.type = "enum";
                StringBuilder o = new StringBuilder();
                for (Object c : rt.getEnumConstants())
                {
                    if (o.length() > 0) o.append(",");
                    o.append(((Enum<?>) c).name());
                }
                r.options = o.toString();
            }
            else r.type = "string";

            // The EFFECTIVE value: invoking the method returns the stored one
            // or the interface default, which is what the panel shows.
            try
            {
                Object v = m.invoke(config);
                if (v == null) r.value = "";
                else if (v instanceof java.awt.Color)
                {
                    java.awt.Color c = (java.awt.Color) v;
                    r.value = String.format("#%02X%02X%02X%02X",
                            c.getAlpha(), c.getRed(), c.getGreen(), c.getBlue());
                }
                else if (v instanceof Enum) r.value = ((Enum<?>) v).name();
                else r.value = String.valueOf(v);
            }
            catch (Throwable t) { r.value = ""; }

            rows.add(r);
        }
        rows.sort((a, b) -> {
            int s = a.section.compareTo(b.section);
            return s != 0 ? s : Integer.compare(a.position, b.position);
        });
        return rows;
    }

    /** Minimal JSON string escaping - this is the only JSON the plugin emits. */
    private static String jsonStr(String s)
    {
        if (s == null) return "\"\"";
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++)
        {
            char c = s.charAt(i);
            switch (c)
            {
                case '"':  b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n");  break;
                case '\r': b.append("\\r");  break;
                case '\t': b.append("\\t");  break;
                default:
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.append('"').toString();
    }

    private void handleFilterRequest(HttpExchange ex)
    {
        StringBuilder reply = new StringBuilder();
        try
        {
            String q = ex.getRequestURI().getRawQuery();

            if (q == null || q.trim().isEmpty())
            {
                // No parameters: report current values so a consumer can
                // verify a write landed, or discover what is configurable.
                for (String[] k : REMOTE_KEYS)
                    reply.append(k[0]).append("=").append(readRemoteKey(k)).append("\n");
                // v2.65: the sets are not single config keys, so report them
                // here or a reader cannot tell which one is live.
                reply.append("entityset_available=").append(esAvailable).append("\n");
                reply.append("entityset_active=").append(esActive).append("\n");

                // v2.69: what is actually STORED, per slot, and what the scan
                // actually USES. The state output only ever said what a
                // filter found, never what it was, which made "typed into the
                // wrong box" and "matched nothing" indistinguishable.
                for (int i = 1; i <= ES_SLOTS; i++)
                {
                    try
                    {
                        String nm = setName(i);
                        String sc = setScenery(i), np = setNpcs(i);
                        String im = setItems(i),   bx = setBoxes(i);
                        String wp = setWaypoints(i);   // 2.78
                        String wg = setWidgets(i);     // 2.83
                        boolean on = setEnabled(i);
                        if (!on && nm.trim().isEmpty() && sc.trim().isEmpty()
                                && np.trim().isEmpty() && im.trim().isEmpty()
                                && bx.trim().isEmpty() && wp.trim().isEmpty()
                                && wg.trim().isEmpty())
                            continue;   // untouched slot, nothing to say
                        reply.append("set").append(i).append("=")
                             .append(nm).append(on ? " :ON" : " :off")
                             .append(" | scenery[").append(sc).append("]")
                             .append(" | npcs[").append(np).append("]")
                             .append(" | items[").append(im).append("]")
                             .append(" | carried[").append(bx).append("]")
                             .append(" | waypoints[").append(wp).append("]")
                             .append(" | widgets[").append(wg).append("]")
                             .append("\n");
                        // 2.78 — ALSO one line per field, machine-readable.
                        // The summary line above is for a person reading
                        // /filter in a browser; a consumer that wants to EDIT
                        // a set needs each field on its own, because a value
                        // may legitimately contain the "|" and "[" the summary
                        // uses as punctuation. Same slot, said twice, for two
                        // different readers.
                        reply.append("set").append(i).append("on=").append(on ? "1" : "0").append("\n");
                        reply.append("set").append(i).append("name=").append(nm).append("\n");
                        reply.append("set").append(i).append("scenery=").append(sc).append("\n");
                        reply.append("set").append(i).append("npcs=").append(np).append("\n");
                        reply.append("set").append(i).append("items=").append(im).append("\n");
                        reply.append("set").append(i).append("carried=").append(bx).append("\n");
                        reply.append("set").append(i).append("waypoints=").append(wp).append("\n");
                        reply.append("set").append(i).append("widgets=").append(wg).append("\n");
                    }
                    catch (Throwable ignored) { }
                }
                reply.append("merged_scenery=").append(esScenery).append("\n");
                reply.append("merged_npcs=").append(esNpcs).append("\n");
                reply.append("merged_items=").append(esItems).append("\n");
                reply.append("merged_carried=").append(esBoxes).append("\n");
                reply.append("merged_widgets=").append(esWidgets).append("\n");
            }
            else
            {
                for (String kv : q.split("&"))
                {
                    int e = kv.indexOf('=');
                    if (e <= 0) continue;
                    String name = kv.substring(0, e).trim().toLowerCase();
                    String val  = urlDecode(kv.substring(e + 1));

                    // v2.65: entityset is not a single config key - it turns
                    // one slot on and every other slot off.
                    if (name.equals("entityset"))
                    {
                        reply.append(activateEntitySet(val));
                        continue;
                    }

                    // 2.78 — WRITE THE SET SLOTS THEMSELVES.
                    // Until now /filter could REPORT the ten sets and activate
                    // one, but not change what is in them, so the only way to
                    // edit a set was the RuneLite side panel on that machine.
                    // That is exactly the half of "setup in the tracker" that
                    // was missing.
                    //
                    // Matched by PATTERN, not by seventy more REMOTE_KEYS rows:
                    // set<N><field> maps straight onto the config key names
                    // (set3Scenery, set10Boxes), so a table would only be a
                    // second spelling of something already spelled once.
                    java.util.regex.Matcher sm = ES_KEY.matcher(name);
                    if (sm.matches())
                    {
                        int slot = Integer.parseInt(sm.group(1));
                        if (slot < 1 || slot > ES_SLOTS)
                        {
                            reply.append("no such set: ").append(slot).append("\n");
                            continue;
                        }
                        String field = ES_FIELDS.get(sm.group(2));
                        String norm  = normaliseRemoteValue(
                                field.equals("Enabled") ? "b" : "s", val);
                        if (norm == null)
                        {
                            reply.append("bad value for ").append(name)
                                 .append(": ").append(val).append("\n");
                            continue;
                        }
                        String cfgKey = "set" + slot + field;
                        synchronized (pendingConfig)
                        {
                            pendingConfig.add(new String[]{ cfgKey, norm });
                        }
                        reply.append("queued ").append(cfgKey).append("=")
                             .append(norm).append("\n");
                        continue;
                    }

                    String[] key = null;
                    for (String[] k : REMOTE_KEYS)
                        if (k[0].equals(name)) { key = k; break; }

                    if (key == null)
                    {
                        reply.append("unknown key: ").append(name).append("\n");
                        continue;
                    }

                    String normalised = normaliseRemoteValue(key[2], val);
                    if (normalised == null)
                    {
                        reply.append("bad value for ").append(name)
                             .append(": ").append(val).append("\n");
                        continue;
                    }

                    synchronized (pendingConfig)
                    {
                        pendingConfig.add(new String[]{ key[1], normalised });
                    }
                    reply.append("queued ").append(name).append("=")
                         .append(normalised).append("\n");
                }
            }
        }
        catch (Throwable t) { reply.append("err ").append(t.getMessage()).append("\n"); }

        try
        {
            byte[] out = reply.toString().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
            ex.sendResponseHeaders(200, out.length);
            ex.getResponseBody().write(out);
            ex.getResponseBody().close();
        }
        catch (Throwable ignored) { }
    }

    // Booleans accept 1/0, true/false, on/off, yes/no. Ints must parse.
    // Strings pass through. null means reject.
    private String normaliseRemoteValue(String type, String val)
    {
        try
        {
            if ("b".equals(type))
            {
                String v = val.trim().toLowerCase();
                if (v.equals("1") || v.equals("true")  || v.equals("on")  || v.equals("yes"))
                    return "true";
                if (v.equals("0") || v.equals("false") || v.equals("off") || v.equals("no"))
                    return "false";
                return null;
            }
            if ("i".equals(type))
            {
                return Integer.toString(Integer.parseInt(val.trim()));
            }
            return val;
        }
        catch (Throwable t) { return null; }
    }

    private String readRemoteKey(String[] k)
    {
        try
        {
            String v = configManager.getConfiguration("ge-visual-aid", k[1]);
            return v == null ? "" : v;
        }
        catch (Throwable t) { return ""; }
    }

    private String urlDecode(String s)
    {
        try { return java.net.URLDecoder.decode(s, "UTF-8"); }
        catch (Throwable t) { return s; }
    }

    // Client thread. Applies queued writes. These are ordinary config writes
    // and persist to the RuneLite profile, exactly as if typed into the panel.
    private void applyPendingConfig()
    {
        List<String[]> batch;
        synchronized (pendingConfig)
        {
            if (pendingConfig.isEmpty()) return;
            batch = new ArrayList<>(pendingConfig);
            pendingConfig.clear();
        }

        for (String[] kv : batch)
        {
            try
            {
                configManager.setConfiguration("ge-visual-aid", kv[0], kv[1]);
                log.info("GEVisualAid remote config: {} = {}", kv[0], kv[1]);
            }
            catch (Throwable t)
            {
                log.warn("GEVisualAid remote config failed for {}: {}", kv[0], t.getMessage());
            }
        }

        // Force the filters and waypoints to re-parse on the next build
        // rather than waiting for a config string to happen to differ.
        waypointSpecRaw = null;
        esSpecRaw       = null;   // v2.65
    }

    // -----------------------------------------------------------------------
    // Shortest Path bridge (V2.33).
    //
    // GET /path?x=..&y=..[&plane=..]   set destination
    // GET /path?clear=1                cancel
    //
    // Runs on an HTTP thread, so it only records the request. Nothing here
    // touches the client.
    // -----------------------------------------------------------------------
    private void handlePathRequest(HttpExchange ex)
    {
        String reply = "err";
        try
        {
            String q = ex.getRequestURI().getRawQuery();
            Map<String, String> p = new HashMap<>();
            if (q != null)
                for (String kv : q.split("&"))
                {
                    int e = kv.indexOf('=');
                    if (e > 0) p.put(kv.substring(0, e).toLowerCase(), kv.substring(e + 1));
                }

            if (p.containsKey("clear"))
            {
                pendingPath = new int[0];
                reply = "cleared";
            }
            else if (p.containsKey("x") && p.containsKey("y"))
            {
                int x  = Integer.parseInt(p.get("x").trim());
                int y  = Integer.parseInt(p.get("y").trim());
                int pl = p.containsKey("plane") ? Integer.parseInt(p.get("plane").trim()) : 0;
                pendingPath = new int[]{ x, y, pl };
                reply = "queued " + x + "," + y + "," + pl;
            }
            else
            {
                reply = "usage: /path?x=X&y=Y[&plane=P]  or  /path?clear=1";
            }
        }
        catch (Throwable t) { reply = "err " + t.getMessage(); }

        try
        {
            byte[] out = reply.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
            ex.sendResponseHeaders(200, out.length);
            ex.getResponseBody().write(out);
            ex.getResponseBody().close();
        }
        catch (Throwable ignored) { }
    }

    // Client thread. Links to Shortest Path lazily and applies the queued
    // request. Everything reflective and everything optional.
    private void applyPendingPath()
    {
        int[] req = pendingPath;
        if (req == null) return;
        pendingPath = null;

        if (!linkShortestPath()) return;

        try
        {
            if (req.length == 0)
            {
                spRestartCall(-1, new HashSet<Integer>());   // empty = cancel
                pathTarget = null;
                log.info("GEVisualAid: shortest path cleared");
                return;
            }

            if (client.getLocalPlayer() == null) return;
            WorldPoint me = client.getLocalPlayer().getWorldLocation();
            if (me == null) return;

            int start  = (Integer) wpuPack.invoke(null, me.getX(), me.getY(), me.getPlane());
            int target = (Integer) wpuPack.invoke(null, req[0], req[1], req[2]);

            HashSet<Integer> ends = new HashSet<>();
            ends.add(Integer.valueOf(target));
            spRestartCall(start, ends);

            pathTarget = req;
            log.info("GEVisualAid: shortest path set to {},{},{}", req[0], req[1], req[2]);
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid shortest path set error: {}", t.getMessage());
        }
    }

    // ONE CALL SITE FOR BOTH SIGNATURES. The two callers should not each
    // have to know which Shortest Path build is installed - that knowledge
    // belongs where the link was made, and duplicating it is how the two
    // drift apart the next time the API moves.
    private void spRestartCall(int start, java.util.Set<Integer> ends) throws Exception
    {
        if ("string_int_targets".equals(spApi))
        {
            // Targets.at() takes the same packed world points the old Set
            // held, so this is an adapter and not a different request. The
            // String is a label the plugin shows for the route.
            Object targets = spTargetsAt.invoke(null, ends);
            spRestart.invoke(spPlugin, "GEVisualAid", Integer.valueOf(start), targets);
        }
        else
        {
            spRestart.invoke(spPlugin, Integer.valueOf(start), ends);
        }
    }

    // Locate ShortestPathPlugin and cache every reflective handle.
    //
    // 2.113 — IT USED TO GIVE UP FOR THE WHOLE SESSION. The line here was
    // `if (spLinkTried && spPlugin == null) return false;`, commented
    // "tried once per session unless it succeeds". So one miss - and the
    // likeliest miss is simply looking before a plugin-hub plugin has
    // finished loading - latched `no_plugin` until RuneLite was restarted.
    //
    // Caught live on 2026-10-19 with the skiller stuck in the MM2 cave:
    //
    //     plugin=Shortest Path|enabled|active     <- this plugin's OWN list
    //     path_plugin_found=false                 <- this plugin's own link
    //     path_state=no_plugin
    //
    // Both of those read the SAME pluginManager.getPlugins(). The list had
    // it and the link said it was not installed, which can only be true if
    // the link never ran again - so the latch was the whole fault, proved
    // without a debugger.
    //
    // This is the third time in this file: 2.75 cached a sub-object that
    // was REPLACED underneath it, 2.92 gated a re-link on a different
    // handle's liveness, and this gated it on having once failed. The rule
    // CLAUDE.md already states - re-read reflected handles rather than
    // caching the ANSWER - applies to "not found" exactly as much as to a
    // stale object. A negative result is not a fact about the session.
    //
    // spLinkTried now only throttles the LOG, which was the thing worth
    // keeping: a line every tick would bury the client log.
    private boolean linkShortestPath()
    {
        if (spPlugin != null && spRestart != null) return true;

        try
        {
            for (Plugin p : pluginManager.getPlugins())
            {
                if (p == null) continue;
                if (!"ShortestPathPlugin".equals(p.getClass().getSimpleName())) continue;
                spPlugin = p;
                break;
            }
            if (spPlugin == null)
            {
                // Logged ONCE. The retry itself is every call now; it is a
                // loop over a handful of plugins and costs nothing, but the
                // log line would be per tick.
                if (!spLinkTried) log.info("GEVisualAid: Shortest Path plugin not found yet - will keep looking");
                spLinkTried = true;
                return false;
            }
            spLinkTried = false;   // so a later loss is reported again

            Class<?> pc = spPlugin.getClass();
            // 2.117 — SHORTEST PATH CHANGED THIS SIGNATURE AND NOTHING SAID SO.
            //
            //   was  restartPathfinding(int, Set<Integer>)
            //   now  restartPathfinding(String, int, Targets)
            //
            // The plugin was still FOUND - the class name matched - so the
            // failure was a NoSuchMethodException inside the link, caught,
            // logged as "link failed" once, and then (before 2.113) never
            // retried. path_state read no_plugin, which blamed the wrong
            // thing entirely: the plugin was right there, enabled and
            // active. Josh's MM2 run walked nowhere for an afternoon.
            //
            // Found from client.log naming the exact missing signature, then
            // javap on the installed jar giving the new one - the 2.100 rule:
            // when a third party moves under you, read THEIR jar, not the
            // wiki and not your own memory.
            //
            // Both are tried, old first, because a VM pinned to an older
            // RuneLite gets an older Shortest Path from the hub (2.99) and
            // must keep working. path_api says which one answered, so this
            // can never again be invisible.
            spRestart = null;
            spApi = "none";
            try
            {
                spRestart = pc.getMethod("restartPathfinding", int.class, java.util.Set.class);
                spApi = "int_set";
            }
            catch (NoSuchMethodException old)
            {
                ClassLoader cl0 = pc.getClassLoader();
                Class<?> targets = cl0.loadClass("shortestpath.pathfinder.Targets");
                spTargetsAt = targets.getMethod("at", java.util.Collection.class);
                spRestart = pc.getMethod("restartPathfinding", String.class, int.class, targets);
                spApi = "string_int_targets";
            }

            spPathfield = pc.getDeclaredField("pathfinder");
            spPathfield.setAccessible(true);

            ClassLoader cl = pc.getClassLoader();
            Class<?> wpu = cl.loadClass("shortestpath.WorldPointUtil");
            wpuPack  = wpu.getMethod("packWorldPoint", int.class, int.class, int.class);
            wpuX     = wpu.getMethod("unpackWorldX", int.class);
            wpuY     = wpu.getMethod("unpackWorldY", int.class);
            wpuPlane = wpu.getMethod("unpackWorldPlane", int.class);

            Class<?> step = cl.loadClass("shortestpath.pathfinder.PathStep");
            spPacked = step.getMethod("getPackedPosition");

            log.info("GEVisualAid: linked to Shortest Path plugin");
            return true;
        }
        catch (Throwable t)
        {
            // THROTTLED. 2.113 made the link retry every call, which is
            // right - but it turned a one-off warning into one per tick,
            // and Josh's log filled with the same line every second. The
            // retry is the fix; the spam was a regression it caused.
            if (!spLinkTried) log.warn("GEVisualAid Shortest Path link failed: {}", t.getMessage());
            spLinkTried = true;
            spPlugin = null;
            return false;
        }
    }

    // Reads the current route and emits the step to click: chosen from the
    // last quarter of the run that is currently on screen, so each click
    // makes as much progress as possible without leaving the viewport.
    private void appendPath(StringBuilder sb, WorldView wv, WorldPoint playerLoc,
                            int scenePlane, boolean canvasOk,
                            int ox, int oy, double dsx, double dsy, Rectangle clip)
    {
        boolean linked = false;
        try { linked = (spPlugin != null && spRestart != null) || linkShortestPath(); }
        catch (Throwable ignored) { }

        sb.append("path_plugin_found=").append(linked).append("\n");
        sb.append("path_target_x=").append(pathTarget != null ? pathTarget[0] : -1).append("\n");
        sb.append("path_target_y=").append(pathTarget != null ? pathTarget[1] : -1).append("\n");
        sb.append("path_target_plane=").append(pathTarget != null ? pathTarget[2] : -1).append("\n");

        if (!linked)      { sb.append("path_state=no_plugin\npath_length=0\n"); return; }
        if (pathTarget == null) { sb.append("path_state=no_target\npath_length=0\n"); return; }

        List<int[]> pts = new ArrayList<>();
        try
        {
            Object pf = spPathfield.get(spPlugin);
            if (pf == null) { sb.append("path_state=calculating\npath_length=0\n"); return; }
            if (spGetPath == null) spGetPath = pf.getClass().getMethod("getPath");

            Object raw = spGetPath.invoke(pf);
            if (!(raw instanceof List)) { sb.append("path_state=calculating\npath_length=0\n"); return; }

            for (Object o : (List<?>) raw)
            {
                if (o == null) continue;
                int packed = (Integer) spPacked.invoke(o);
                pts.add(new int[]{
                        (Integer) wpuX.invoke(null, packed),
                        (Integer) wpuY.invoke(null, packed),
                        (Integer) wpuPlane.invoke(null, packed) });
            }
        }
        catch (Throwable t)
        {
            sb.append("path_state=error\npath_length=0\n");
            log.warn("GEVisualAid path read error: {}", t.getMessage());
            return;
        }

        sb.append("path_length=").append(pts.size()).append("\n");
        if (pts.isEmpty()) { sb.append("path_state=no_path\n"); return; }

        // Walk the path and keep the run of steps that resolve on screen.
        int firstVis = -1, lastVis = -1;
        for (int i = 0; i < pts.size(); i++)
        {
            int[] q = pts.get(i);
            try
            {
                Object[] r = resolveTile(wv, q[0], q[1], q[2], canvasOk, ox, oy, dsx, dsy, clip);
                if (r[1] != null) { if (firstVis < 0) firstVis = i; lastVis = i; }
            }
            catch (Throwable ignored) { }
        }

        sb.append("path_visible_count=").append(lastVis < 0 ? 0 : (lastVis - firstVis + 1)).append("\n");
        if (lastVis < 0)
        {
            sb.append("path_state=offscreen\n");
            appendBox(sb, "path_step_", null);
            return;
        }

        // Last quarter of the visible run, inclusive of its far end.
        int span  = lastVis - firstVis + 1;
        int qStart = lastVis - Math.max(0, (span / 4) - 1);
        if (qStart < firstVis) qStart = firstVis;
        int pick = qStart + (qStart >= lastVis ? 0 : (int) (Math.random() * (lastVis - qStart + 1)));
        if (pick > lastVis) pick = lastVis;

        int[] chosen = pts.get(pick);
        String state = "offscreen";
        int[]  box   = null;
        try
        {
            Object[] r = resolveTile(wv, chosen[0], chosen[1], chosen[2],
                    canvasOk, ox, oy, dsx, dsy, clip);
            state = (String) r[0];
            box   = (int[])  r[1];
        }
        catch (Throwable ignored) { state = "error"; }

        // V2.48: transports for the edge the player is currently on. This is
        // why a path step can sit on the tile you are stood on — the step is
        // a teleport, not a walk, and this says which one and which key.
        appendPathTransports(sb, pts);

        sb.append("path_state=").append(box != null ? "ok" : state).append("\n");
        sb.append("path_step_index=").append(pick).append("\n");
        sb.append("path_remaining=").append(pts.size() - pick).append("\n");
        sb.append("path_step_world_x=").append(chosen[0]).append("\n");
        sb.append("path_step_world_y=").append(chosen[1]).append("\n");
        sb.append("path_step_plane=").append(chosen[2]).append("\n");
        appendBox(sb, "path_step_", box);
    }

    // -----------------------------------------------------------------------
    // Shortest Path transports for the current edge (V2.48).
    //
    // transportsForEdge(currentStep, nextStep) is public on the plugin and
    // returns the candidate transports between two path steps, each carrying
    // a display info string — "Teleport to house", "Jewellery box (C)" and so
    // on. Emitted whole, plus a parsed key where a trailing letter or digit
    // is present, so the consumer need not pattern-match the sentence.
    // -----------------------------------------------------------------------
    private void appendPathTransports(StringBuilder sb, List<int[]> pts)
    {
        int count = 0;
        try
        {
            if (spPathfield == null || spPlugin == null || pts.size() < 2)
            {
                sb.append("path_transport_count=0\n");
                return;
            }

            Object pf = spPathfield.get(spPlugin);
            if (pf == null) { sb.append("path_transport_count=0\n"); return; }
            Object raw = spGetPath.invoke(pf);
            if (!(raw instanceof List)) { sb.append("path_transport_count=0\n"); return; }
            List<?> steps = (List<?>) raw;
            if (steps.size() < 2) { sb.append("path_transport_count=0\n"); return; }

            // Find where the player is on the path, and look at that edge.
            int at = 0;
            WorldPoint me = client.getLocalPlayer() == null
                    ? null : client.getLocalPlayer().getWorldLocation();
            if (me != null)
            {
                int best = Integer.MAX_VALUE;
                for (int i = 0; i < pts.size(); i++)
                {
                    int[] q = pts.get(i);
                    int d = Math.max(Math.abs(q[0] - me.getX()), Math.abs(q[1] - me.getY()));
                    if (d < best) { best = d; at = i; }
                }
            }
            if (at >= steps.size() - 1) at = steps.size() - 2;

            if (spTransports == null)
                spTransports = spPlugin.getClass().getMethod("transportsForEdge",
                        steps.get(0).getClass(), steps.get(0).getClass());

            Object res = spTransports.invoke(spPlugin, steps.get(at), steps.get(at + 1));
            if (!(res instanceof java.util.Collection))
            {
                sb.append("path_transport_count=0\n");
                return;
            }

            StringBuilder body = new StringBuilder();
            for (Object t : (java.util.Collection<?>) res)
            {
                if (t == null || count >= 4) continue;
                String info = "";
                try
                {
                    if (spTrInfo == null)
                        spTrInfo = t.getClass().getMethod("getDisplayInfo");
                    Object o = spTrInfo.invoke(t);
                    info = o == null ? "" : o.toString().replace("\n", " ").trim();
                }
                catch (Throwable ignored) { }

                String type = "";
                try
                {
                    if (spTrType == null) spTrType = t.getClass().getMethod("getType");
                    Object o = spTrType.invoke(t);
                    type = o == null ? "" : o.toString();
                }
                catch (Throwable ignored) { }

                String k = "path_transport_" + count + "_";
                body.append(k).append("info=").append(info).append("\n");
                body.append(k).append("type=").append(type).append("\n");
                body.append(k).append("key=").append(trailingKey(info)).append("\n");
                count++;
            }
            sb.append("path_transport_count=").append(count).append("\n");
            sb.append(body);
            return;
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid transport read error: {}", t.getMessage());
        }
        sb.append("path_transport_count=").append(count).append("\n");
    }

    // Pull a trailing option key out of a display string — the letter or
    // number to press, as in "Jewellery box (C)" or "Spirit tree 3".
    private String trailingKey(String info)
    {
        try
        {
            if (info == null || info.isEmpty()) return "";
            String s = info.trim();
            if (s.endsWith(")"))
            {
                int open = s.lastIndexOf('(');
                if (open >= 0)
                {
                    String inner = s.substring(open + 1, s.length() - 1).trim();
                    if (inner.length() <= 2) return inner;
                }
            }
            int sp = s.lastIndexOf(' ');
            if (sp > 0 && sp < s.length() - 1)
            {
                String last = s.substring(sp + 1);
                if (last.length() <= 2 && last.matches("[A-Za-z0-9]+")) return last;
            }
        }
        catch (Throwable ignored) { }
        return "";
    }

    // -----------------------------------------------------------------------
    // Loading lines. The scene reloads when the player crosses scene
    // coordinate 16 or 88 — the same boundary RuneLite devtools draws. In
    // world terms that is base+16 and base+88 on each axis.
    //
    // Worth knowing in advance rather than after: a scene reload shifts
    // scene_base_x/y and invalidates every cached screen coordinate.
    // -----------------------------------------------------------------------
    private static final int LOAD_LINE_NEAR = 16;
    private static final int LOAD_LINE_FAR  = 88;

    private void appendLoadingLines(StringBuilder sb, WorldView wv, WorldPoint playerLoc,
                                    int scenePlane, boolean canvasOk,
                                    int ox, int oy, double dsx, double dsy, Rectangle clip)
    {
        try
        {
            int baseX = wv.getBaseX();
            int baseY = wv.getBaseY();
            int plane = scenePlane < 0 ? 0 : scenePlane;

            int west  = baseX + LOAD_LINE_NEAR;
            int east  = baseX + LOAD_LINE_FAR;
            int south = baseY + LOAD_LINE_NEAR;
            int north = baseY + LOAD_LINE_FAR;

            int dW = playerLoc.getX() - west;
            int dE = east  - playerLoc.getX();
            int dS = playerLoc.getY() - south;
            int dN = north - playerLoc.getY();

            sb.append("load_west_x=").append(west).append("\n");
            sb.append("load_east_x=").append(east).append("\n");
            sb.append("load_south_y=").append(south).append("\n");
            sb.append("load_north_y=").append(north).append("\n");
            sb.append("load_dist_west=").append(dW).append("\n");
            sb.append("load_dist_east=").append(dE).append("\n");
            sb.append("load_dist_south=").append(dS).append("\n");
            sb.append("load_dist_north=").append(dN).append("\n");

            // Nearest boundary, and the point on it straight out from the
            // player — negative means already past it, which happens briefly
            // before the reload lands.
            String dir = "west";
            int    best = dW;
            if (dE < best) { best = dE; dir = "east";  }
            if (dS < best) { best = dS; dir = "south"; }
            if (dN < best) { best = dN; dir = "north"; }

            int tx, ty;
            if ("west".equals(dir))       { tx = west;  ty = playerLoc.getY(); }
            else if ("east".equals(dir))  { tx = east;  ty = playerLoc.getY(); }
            else if ("south".equals(dir)) { tx = playerLoc.getX(); ty = south; }
            else                          { tx = playerLoc.getX(); ty = north; }

            sb.append("load_nearest=").append(dir).append("\n");
            sb.append("load_nearest_dist=").append(best).append("\n");
            sb.append("load_nearest_world_x=").append(tx).append("\n");
            sb.append("load_nearest_world_y=").append(ty).append("\n");

            String state = "offline";
            int[]  box   = null;
            try
            {
                Object[] r = resolveTile(wv, tx, ty, plane, canvasOk, ox, oy, dsx, dsy, clip);
                state = (String) r[0];
                box   = (int[])  r[1];
            }
            catch (Throwable ignored) { state = "error"; }
            sb.append("load_nearest_state=").append(state).append("\n");
            appendBox(sb, "load_nearest_", box);
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid loading line error: {}", t.getMessage());
        }
    }

    // -----------------------------------------------------------------------
    // Movement flags from WorldView.getCollisionMaps() — the same data
    // devtools' "Valid movement" overlay uses.
    //
    // A step is walkable when the tile being left does not block that
    // direction AND the tile being entered is not fully blocked. Raw flag
    // ints are emitted alongside so anything the booleans do not cover can
    // still be decoded by the consumer.
    // -----------------------------------------------------------------------
    private static final String[] MOVE_DIRS  = { "n", "ne", "e", "se", "s", "sw", "w", "nw" };
    private static final int[]    MOVE_DX    = {   0,    1,   1,    1,   0,   -1,  -1,   -1 };
    private static final int[]    MOVE_DY    = {   1,    1,   0,   -1,  -1,   -1,   0,    1 };
    // CollisionDataFlag: NW 0x1, N 0x2, NE 0x4, E 0x8, SE 0x10, S 0x20, SW 0x40, W 0x80
    private static final int[]    MOVE_BLOCK = { 0x2, 0x4, 0x8, 0x10, 0x20, 0x40, 0x80, 0x1 };
    // OBJECT 0x100 | FLOOR_DECORATION 0x40000 | FLOOR 0x200000 (eg. water)
    private static final int      BLOCK_FULL = 0x100 | 0x40000 | 0x200000;

    private void appendMovementFlags(StringBuilder sb, WorldView wv, WorldPoint playerLoc,
                                     int[] hover, int scenePlane, boolean canvasOk,
                                     int ox, int oy, double dsx, double dsy, Rectangle clip)
    {
        try
        {
            int plane = scenePlane < 0 ? 0 : scenePlane;
            int[][] flags = null;
            try
            {
                CollisionData[] maps = wv.getCollisionMaps();
                if (maps != null && plane >= 0 && plane < maps.length && maps[plane] != null)
                    flags = maps[plane].getFlags();
            }
            catch (Throwable ignored) { }

            sb.append("move_flags_available=").append(flags != null).append("\n");

            int pf = tileFlags(flags, wv, playerLoc.getX(), playerLoc.getY());
            sb.append("move_flags_player=").append(pf).append("\n");
            sb.append("move_flags_hover=")
              .append(hover != null ? tileFlags(flags, wv, hover[0], hover[1]) : -1)
              .append("\n");

            for (int i = 0; i < MOVE_DIRS.length; i++)
            {
                int nx = playerLoc.getX() + MOVE_DX[i];
                int ny = playerLoc.getY() + MOVE_DY[i];
                int nf = tileFlags(flags, wv, nx, ny);

                boolean walkable = flags != null
                        && pf >= 0 && nf >= 0
                        && (pf & MOVE_BLOCK[i]) == 0
                        && (nf & BLOCK_FULL)    == 0;

                String state = "offline";
                int[]  box   = null;
                try
                {
                    Object[] r = resolveTile(wv, nx, ny, plane, canvasOk, ox, oy, dsx, dsy, clip);
                    state = (String) r[0];
                    box   = (int[])  r[1];
                }
                catch (Throwable ignored) { state = "error"; }

                String k = "move_" + MOVE_DIRS[i] + "_";
                sb.append(k).append("walkable=").append(walkable).append("\n");
                sb.append(k).append("flags=").append(nf).append("\n");
                sb.append(k).append("world_x=").append(nx).append("\n");
                sb.append(k).append("world_y=").append(ny).append("\n");
                sb.append(k).append("state=").append(state).append("\n");
                sb.append(k).append("click_x1=").append(box != null ? box[6] : -1).append("\n");
                sb.append(k).append("click_y1=").append(box != null ? box[7] : -1).append("\n");
                sb.append(k).append("click_x2=").append(box != null ? box[8] : -1).append("\n");
                sb.append(k).append("click_y2=").append(box != null ? box[9] : -1).append("\n");
            }
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid movement flag error: {}", t.getMessage());
        }
    }

    // Raw collision flags for a world tile, or -1 when outside the scene.
    private int tileFlags(int[][] flags, WorldView wv, int wx, int wy)
    {
        try
        {
            if (flags == null) return -1;
            int sx = wx - wv.getBaseX();
            int sy = wy - wv.getBaseY();
            if (sx < 0 || sx >= flags.length)     return -1;
            if (sy < 0 || sy >= flags[sx].length) return -1;
            return flags[sx][sy];
        }
        catch (Throwable t) { return -1; }
    }

    // -----------------------------------------------------------------------
    // Ground items within a radius of the player, matching a filter of names
    // and/or item IDs. Sorted nearest first and capped.
    //
    // The scan is bounded by radius rather than sweeping the scene, so it is
    // far cheaper than the hover scan; item name lookups only happen at all
    // if the filter actually contains a non-numeric token.
    // -----------------------------------------------------------------------
    private void appendGroundItems(StringBuilder sb, WorldView wv, WorldPoint playerLoc,
                                   int playerYaw, int scenePlane, boolean canvasOk,
                                   int ox, int oy, double dsx, double dsy, Rectangle clip)
    {
        List<Object[]>     found     = new ArrayList<>();
        List<EntityFilter> giFilters = new ArrayList<>();
        try
        {
            if (playerLoc == null) { sb.append("gi_count=0\n"); return; }

            giFilters = parseEntityFilter(esItems);   // v2.65: always-on + enabled sets
            if (giFilters.isEmpty()) { sb.append("gi_count=0\n"); return; }

            int gRadius = clampInt(config.objectSearchRadius(), 1, 52);
            int radius  = maxFilterRadius(giFilters, gRadius, playerLoc);
            int max     = clampInt(config.objectMaxResults(),   1, 12);
            int tol     = anchorTolerance();
            int plane  = scenePlane < 0 ? 0 : scenePlane;
            int tick   = client.getTickCount();

            Tile[][][] tiles = wv.getScene().getTiles();
            if (tiles == null || plane >= tiles.length) { sb.append("gi_count=0\n"); return; }

            for (int wx = playerLoc.getX() - radius; wx <= playerLoc.getX() + radius; wx++)
            {
                for (int wy = playerLoc.getY() - radius; wy <= playerLoc.getY() + radius; wy++)
                {
                    int sx = wx - wv.getBaseX();
                    int sy = wy - wv.getBaseY();
                    if (sx < 0 || sx >= tiles[plane].length)     continue;
                    if (sy < 0 || sy >= tiles[plane][sx].length) continue;

                    Tile t = tiles[plane][sx][sy];
                    if (t == null) continue;
                    List<TileItem> items = t.getGroundItems();
                    if (items == null || items.isEmpty()) continue;

                    int ddx = wx - playerLoc.getX();
                    int ddy = wy - playerLoc.getY();
                    int tdist = (int) Math.round(Math.sqrt((double) ddx * ddx + (double) ddy * ddy));

                    for (TileItem it : items)
                    {
                        if (it == null) continue;
                        // V2.30: id/anchor pass first, name only if it could help.
                        // V2.39: and only within this entry's own radius.
                        String iname = "";
                        EntityFilter mf = matchFilter(giFilters, it.getId(), "", "",
                                wx, wy, plane, tol, tdist, gRadius);
                        if (mf == null && needsName(giFilters, wx, wy, plane, tol, tdist, gRadius))
                        {
                            iname = safeItemName(it.getId());
                            mf = matchFilter(giFilters, it.getId(), iname, "",
                                    wx, wy, plane, tol, tdist, gRadius);
                        }
                        if (mf == null) continue;
                        if (iname.isEmpty()) iname = safeItemName(it.getId());

                        // getDespawnTime() is a server TICK, not a duration.
                        int  dt   = it.getDespawnTime();
                        long left = (long) dt - tick;
                        if (left < 0 || left > 30000) left = -1;   // unknown / not witnessed

                        int dist = tdist;

                        found.add(new Object[]{ dist, it.getId(), iname, it.getQuantity(),
                                wx, wy, plane, left, mf });
                    }
                }
            }

            found.sort((a, b) -> Integer.compare((Integer) a[0], (Integer) b[0]));
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid ground item scan error: {}", t.getMessage());
        }

        int giMax = 32;
        try { giMax = clampInt(config.objectMaxResults(), 1, 32); } catch (Throwable ignored) { }
        List<Object[]> sel = selectResults(giFilters, found, 8, giMax);

        sb.append("gi_count=").append(sel.size()).append("\n");
        appendLabelCounts(sb, "gi", giFilters);
        for (int i = 0; i < sel.size(); i++)
        {
            String   key = (String)   sel.get(i)[0];
            Object[] f   = (Object[]) sel.get(i)[1];
            String   k   = "gi_" + key + "_";

            if (f == null)
            {
                sb.append(k).append("state=not_found\n");
                sb.append(k).append("visible=false\n");
                appendBox(sb, k, null);
                continue;
            }

            int      wx = (Integer) f[4];
            int      wy = (Integer) f[5];
            int      pl = (Integer) f[6];
            long     lf = (Long)    f[7];

            String state = "offline";
            int[]  box   = null;
            try
            {
                // 2.76: lifted - these are items ON the tile, not the tile.
                Object[] r = resolveTile(wv, wx, wy, pl, canvasOk, ox, oy, dsx, dsy, clip, true);
                state = (String) r[0];
                box   = (int[])  r[1];
            }
            catch (Throwable ignored) { state = "error"; }

            Object[] bear = bearingTo(playerLoc, wx, wy, playerYaw);

            sb.append(k).append("id=").append(f[1]).append("\n");
            sb.append(k).append("name=").append(f[2]).append("\n");
            sb.append(k).append("qty=").append(f[3]).append("\n");
            // 2.120 - DOES IT STACK? Josh, inventory full on gargoyles:
            // "its not picking up the gold ore, im full but its stackable
            // and i have it in my inventory." A stackable or NOTED item
            // joins a stack you already carry and needs no free slot, so a
            // bare free-slot test walks away from it. The consumer cannot
            // work this out from the feed: qty is what is ON THE FLOOR, and
            // a single noted ore is qty 1 exactly like an unnoted one.
            //
            // Read off the ItemComposition, which the name already comes
            // from - no second lookup and no table to rot. getNote() is -1
            // for an ordinary item and 799 for a note, which is why NOTED
            // is reported separately rather than folded into stacks: they
            // are different facts and only one of them is about stacking.
            sb.append(k).append("stacks=").append(giStacks(f[1])).append("\n");
            sb.append(k).append("noted=").append(giNoted(f[1])).append("\n");
            sb.append(k).append("world_x=").append(wx).append("\n");
            sb.append(k).append("world_y=").append(wy).append("\n");
            sb.append(k).append("plane=").append(pl).append("\n");
            sb.append(k).append("dist_tiles=").append(f[0]).append("\n");
            sb.append(k).append("state=").append(state).append("\n");
            sb.append(k).append("visible=").append(box != null).append("\n");
            appendBox(sb, k, box);
            sb.append(k).append("despawn_ticks=").append(lf).append("\n");
            sb.append(k).append("despawn_seconds=").append(lf < 0 ? -1 : Math.round(lf * 0.6)).append("\n");
            sb.append(k).append("rel_bearing_deg=").append(bear[2]).append("\n");
            sb.append(k).append("direction=").append(bear[3]).append("\n");
        }
    }

    // -----------------------------------------------------------------------
    // Live NPCs matching a filter of IDs and/or names, nearest first.
    //
    // The click box comes from the NPC's own convex hull where available —
    // that is the real model clickbox, which is what the game itself hit-tests
    // — rather than the tile underneath, which is wrong for large or moving
    // NPCs. Falls back to the tile polygon when the hull is not built.
    // -----------------------------------------------------------------------
    private void appendNpcs(StringBuilder sb, WorldView wv, WorldPoint playerLoc,
                            int playerYaw, boolean canvasOk,
                            int ox, int oy, double dsx, double dsy, Rectangle clip)
    {
        List<Object[]>     found      = new ArrayList<>();
        List<EntityFilter> npcFilters = new ArrayList<>();
        try
        {
            npcFilters = parseEntityFilter(esNpcs);   // v2.65: always-on + enabled sets
            if (npcFilters.isEmpty()) { sb.append("npc_count=0\n"); return; }
            int tol     = anchorTolerance();
            // V2.39: NPCs are not swept by radius, but a per-entry radius
            // still constrains which matches are accepted. Default is 52,
            // i.e. no constraint, matching pre-2.39 behaviour.
            int gRadius = 52;

            for (NPC n : wv.npcs())
            {
                if (n == null) continue;
                String nm = n.getName();
                WorldPoint w = n.getWorldLocation();
                int nwx = w != null ? w.getX() : Integer.MIN_VALUE;
                int nwy = w != null ? w.getY() : Integer.MIN_VALUE;
                int npl = w != null ? w.getPlane() : -1;
                int ndist = -1;
                if (playerLoc != null && w != null)
                {
                    int ndx = nwx - playerLoc.getX();
                    int ndy = nwy - playerLoc.getY();
                    ndist = (int) Math.round(Math.sqrt((double) ndx * ndx + (double) ndy * ndy));
                }
                EntityFilter mf = matchFilter(npcFilters, n.getId(), nm == null ? "" : nm, "",
                        nwx, nwy, npl, tol, ndist, gRadius);
                if (mf == null) continue;
                found.add(new Object[]{ npcDist(playerLoc, n), n, mf });
            }

            found.sort((a, b) -> Integer.compare((Integer) a[0], (Integer) b[0]));
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid npc scan error: {}", t.getMessage());
        }

        int npcMax = 32;
        try { npcMax = clampInt(config.objectMaxResults(), 1, 32); } catch (Throwable ignored) { }
        List<Object[]> sel = selectResults(npcFilters, found, 2, npcMax);

        sb.append("npc_count=").append(sel.size()).append("\n");
        appendLabelCounts(sb, "npc", npcFilters);
        for (int i = 0; i < sel.size(); i++)
        {
            String   key = (String)   sel.get(i)[0];
            Object[] row = (Object[]) sel.get(i)[1];
            String   k   = "npc_" + key + "_";

            if (row == null)
            {
                sb.append(k).append("state=not_found\n");
                sb.append(k).append("visible=false\n");
                appendBox(sb, k, null);
                continue;
            }
            final NPC n = (NPC) row[1];

            int wx = -1, wy = -1, pl = -1;
            String state = "offscreen";
            int[]  box   = null;
            try
            {
                WorldPoint w = n.getWorldLocation();
                if (w != null) { wx = w.getX(); wy = w.getY(); pl = w.getPlane(); }

                Shape hull = n.getConvexHull();
                if (hull != null && canvasOk)
                {
                    Rectangle hb = hull.getBounds();
                    if (hb.width > 0 && hb.height > 0)
                    {
                        int cx = hb.x + hb.width  / 2;
                        int cy = hb.y + hb.height / 2;
                        int[] inner = inscribedBox(hull, cx, cy, hb, clip);
                        if (inner != null)
                        {
                            box = new int[]{
                                    (int) ((ox + cx)                 * dsx),
                                    (int) ((oy + cy)                 * dsy),
                                    (int) ((ox + hb.x)               * dsx),
                                    (int) ((oy + hb.y)               * dsy),
                                    (int) ((ox + hb.x + hb.width)    * dsx),
                                    (int) ((oy + hb.y + hb.height)   * dsy),
                                    (int) ((ox + inner[0])           * dsx),
                                    (int) ((oy + inner[1])           * dsy),
                                    (int) ((ox + inner[2])           * dsx),
                                    (int) ((oy + inner[3])           * dsy)
                            };
                            state = "ok";
                        }
                    }
                }
                if (box == null && wx >= 0)
                {
                    // Fallback: the tile the NPC stands on.
                    Object[] r = resolveTile(wv, wx, wy, pl, canvasOk, ox, oy, dsx, dsy, clip);
                    String st = (String) r[0];
                    box = (int[]) r[1];
                    state = box != null ? "ok_tile" : st;
                }
            }
            catch (Throwable ignored) { state = "error"; }

            Object[] bear = (playerLoc != null && wx >= 0)
                    ? bearingTo(playerLoc, wx, wy, playerYaw)
                    : new Object[]{ -1, -1, -999, "UNKNOWN" };

            sb.append(k).append("id=").append(safeNpcId(n)).append("\n");
            sb.append(k).append("name=").append(n.getName() == null ? "" : n.getName()).append("\n");
            sb.append(k).append("index=").append(safeNpcIndex(n)).append("\n");
            sb.append(k).append("world_x=").append(wx).append("\n");
            sb.append(k).append("world_y=").append(wy).append("\n");
            sb.append(k).append("plane=").append(pl).append("\n");
            sb.append(k).append("dist_tiles=").append(bear[0]).append("\n");
            sb.append(k).append("state=").append(state).append("\n");
            sb.append(k).append("visible=").append(box != null).append("\n");
            appendBox(sb, k, box);
            sb.append(k).append("health_ratio=").append(safeInt(() -> n.getHealthRatio())).append("\n");
            sb.append(k).append("health_scale=").append(safeInt(() -> n.getHealthScale())).append("\n");
            sb.append(k).append("animation=").append(safeInt(() -> n.getAnimation())).append("\n");
            sb.append(k).append("interacting=").append(safeInteracting(n)).append("\n");
            sb.append(k).append("rel_bearing_deg=").append(bear[2]).append("\n");
            sb.append(k).append("direction=").append(bear[3]).append("\n");
        }
    }

    // -----------------------------------------------------------------------
    // Scenery (cave entrances, doors, ladders, banks, trees...) within the
    // search radius, matching a filter of names and/or object IDs.
    //
    // Covers all four scenery layers. Deduplicated on TileObject.getHash()
    // because a multi-tile object is reported by every tile it covers.
    // -----------------------------------------------------------------------
    // 2.120 - both guarded: an id the cache does not know must not take
    // the whole ground-item block down, and "I could not tell" has to
    // read as "does not stack" so a full inventory is never ignored on a
    // guess. Same -1-is-not-a-number rule as everywhere else here.
    private boolean giStacks(Object id)
    {
        try
        {
            if (!(id instanceof Integer)) return false;
            net.runelite.api.ItemComposition c = itemManager.getItemComposition((Integer) id);
            return c != null && (c.isStackable() || c.getNote() != -1);
        }
        catch (Throwable t) { return false; }
    }

    private boolean giNoted(Object id)
    {
        try
        {
            if (!(id instanceof Integer)) return false;
            net.runelite.api.ItemComposition c = itemManager.getItemComposition((Integer) id);
            return c != null && c.getNote() != -1;
        }
        catch (Throwable t) { return false; }
    }

    private void appendGameObjects(StringBuilder sb, WorldView wv, WorldPoint playerLoc,
                                   int playerYaw, int scenePlane, boolean canvasOk,
                                   int ox, int oy, double dsx, double dsy, Rectangle clip)
    {
        List<Object[]>     found     = new ArrayList<>();
        List<EntityFilter> goFilters = new ArrayList<>();
        try
        {
            if (playerLoc == null) { sb.append("go_count=0\n"); return; }

            goFilters = parseEntityFilter(esScenery);   // v2.65: always-on + enabled sets
            if (goFilters.isEmpty()) { sb.append("go_count=0\n"); return; }

            int gRadius = clampInt(config.objectSearchRadius(), 1, 52);
            int radius  = maxFilterRadius(goFilters, gRadius, playerLoc);
            int tol     = anchorTolerance();
            int plane   = scenePlane < 0 ? 0 : scenePlane;

            Tile[][][] tiles = wv.getScene().getTiles();
            if (tiles == null || plane >= tiles.length) { sb.append("go_count=0\n"); return; }

            HashSet<Long> seen = new HashSet<>();

            for (int wx = playerLoc.getX() - radius; wx <= playerLoc.getX() + radius; wx++)
            {
                for (int wy = playerLoc.getY() - radius; wy <= playerLoc.getY() + radius; wy++)
                {
                    int sx = wx - wv.getBaseX();
                    int sy = wy - wv.getBaseY();
                    if (sx < 0 || sx >= tiles[plane].length)     continue;
                    if (sy < 0 || sy >= tiles[plane][sx].length) continue;

                    Tile t = tiles[plane][sx][sy];
                    if (t == null) continue;

                    GameObject[] gos = t.getGameObjects();
                    if (gos != null)
                        for (GameObject g : gos)
                            considerObject(g, "game", goFilters, tol, gRadius, seen, found, playerLoc);

                    considerObject(t.getWallObject(),       "wall",       goFilters, tol, gRadius, seen, found, playerLoc);
                    considerObject(t.getDecorativeObject(), "decorative", goFilters, tol, gRadius, seen, found, playerLoc);
                    considerObject(t.getGroundObject(),     "ground",     goFilters, tol, gRadius, seen, found, playerLoc);
                }
            }

            found.sort((a, b) -> Integer.compare((Integer) a[0], (Integer) b[0]));
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid game object scan error: {}", t.getMessage());
        }

        int goMax = 12;
        try { goMax = clampInt(config.objectMaxResults(), 1, 12); } catch (Throwable ignored) { }
        List<Object[]> sel = selectResults(goFilters, found, 8, goMax);

        sb.append("go_count=").append(sel.size()).append("\n");
        appendLabelCounts(sb, "go", goFilters);
        for (int i = 0; i < sel.size(); i++)
        {
            String   key = (String)   sel.get(i)[0];
            Object[] f   = (Object[]) sel.get(i)[1];
            String   k   = "go_" + key + "_";

            if (f == null)
            {
                sb.append(k).append("state=not_found\n");
                sb.append(k).append("visible=false\n");
                appendBox(sb, k, null);
                continue;
            }

            TileObject to  = (TileObject) f[4];
            int        wx  = (Integer) f[5];
            int        wy  = (Integer) f[6];
            int        pl  = (Integer) f[7];

            String state = "offscreen";
            int[]  box   = null;
            try
            {
                Shape shape = null;
                try { shape = to.getClickbox(); } catch (Throwable ignored) { }
                if (shape == null && to instanceof GameObject)
                {
                    try { shape = ((GameObject) to).getConvexHull(); } catch (Throwable ignored) { }
                }

                if (shape != null && canvasOk)
                {
                    Rectangle hb = shape.getBounds();
                    if (hb.width > 0 && hb.height > 0)
                    {
                        int cx = hb.x + hb.width  / 2;
                        int cy = hb.y + hb.height / 2;
                        int[] inner = inscribedBox(shape, cx, cy, hb, clip);
                        if (inner != null)
                        {
                            box = new int[]{
                                    (int) ((ox + cx)               * dsx),
                                    (int) ((oy + cy)               * dsy),
                                    (int) ((ox + hb.x)             * dsx),
                                    (int) ((oy + hb.y)             * dsy),
                                    (int) ((ox + hb.x + hb.width)  * dsx),
                                    (int) ((oy + hb.y + hb.height) * dsy),
                                    (int) ((ox + inner[0])         * dsx),
                                    (int) ((oy + inner[1])         * dsy),
                                    (int) ((ox + inner[2])         * dsx),
                                    (int) ((oy + inner[3])         * dsy)
                            };
                            state = "ok";
                        }
                    }
                }
                if (box == null)
                {
                    // Fallback: the tile the object is anchored to.
                    Object[] r = resolveTile(wv, wx, wy, pl, canvasOk, ox, oy, dsx, dsy, clip);
                    String st = (String) r[0];
                    box   = (int[]) r[1];
                    state = box != null ? "ok_tile" : st;
                }
            }
            catch (Throwable ignored) { state = "error"; }

            Object[] bear = bearingTo(playerLoc, wx, wy, playerYaw);

            sb.append(k).append("id=").append(f[1]).append("\n");
            sb.append(k).append("name=").append(f[2]).append("\n");
            sb.append(k).append("type=").append(f[3]).append("\n");
            sb.append(k).append("actions=").append(f[9]).append("\n");
            sb.append(k).append("world_x=").append(wx).append("\n");
            sb.append(k).append("world_y=").append(wy).append("\n");
            sb.append(k).append("plane=").append(pl).append("\n");
            sb.append(k).append("dist_tiles=").append(f[0]).append("\n");
            sb.append(k).append("state=").append(state).append("\n");
            sb.append(k).append("visible=").append(box != null).append("\n");
            appendBox(sb, k, box);
            sb.append(k).append("animation=").append(objectAnimation(to)).append("\n");
            sb.append(k).append("rel_bearing_deg=").append(bear[2]).append("\n");
            sb.append(k).append("direction=").append(bear[3]).append("\n");
        }
    }

    // V2.54: animation id of an animated scenery object, or -1.
    //
    // A static GameObject has a Model renderable and never animates. One that
    // does animate carries a DynamicObject instead, and that is the only place
    // the current animation id lives -- ObjectComposition has no such field.
    // Needed to tell apart states of one object id, e.g. a crystal extractor
    // mid-charge from one that is charged and ready to click.
    private int objectAnimation(TileObject to)
    {
        try
        {
            if (to instanceof GameObject)
            {
                Renderable r = ((GameObject) to).getRenderable();
                if (r instanceof DynamicObject)
                {
                    Animation a = ((DynamicObject) r).getAnimation();
                    if (a != null) return a.getId();
                }
            }
        }
        catch (Throwable ignored) { }
        return -1;
    }

    // Test one scenery object against the filter and add it if it matches and
    // has not already been seen. Multi-tile objects appear on every tile they
    // cover, hence the hash set.
    private void considerObject(TileObject o, String type,
                                List<EntityFilter> filters, int tol, int gRadius,
                                HashSet<Long> seen, List<Object[]> out,
                                WorldPoint playerLoc)
    {
        try
        {
            if (o == null) return;
            long hash = o.getHash();
            if (!seen.add(hash)) return;

            WorldPoint w = o.getWorldLocation();
            if (w == null) return;

            int id = o.getId();
            int wx = w.getX(), wy = w.getY(), wp = w.getPlane();

            int odx = wx - playerLoc.getX();
            int ody = wy - playerLoc.getY();
            int dist = (int) Math.round(Math.sqrt((double) odx * odx + (double) ody * ody));

            // V2.30: id and anchor first — both free. Only resolve the name
            // when a name or wildcard filter could still match at this spot,
            // which keeps a full radius scan cheap.
            // V2.39: and only when the entry's own radius reaches this far.
            String name    = "";
            String actions = "";
            EntityFilter mf = matchFilter(filters, id, "", "", wx, wy, wp, tol, dist, gRadius);
            if (mf == null && needsName(filters, wx, wy, wp, tol, dist, gRadius))
            {
                String[] info = objectInfo(id);
                name    = info[0];
                actions = info[1];
                mf = matchFilter(filters, id, name, actions, wx, wy, wp, tol, dist, gRadius);
            }
            if (mf == null) return;
            if (name.isEmpty() && actions.isEmpty())
            {
                String[] info = objectInfo(id);
                name    = info[0];
                actions = info[1];
            }

            out.add(new Object[]{ dist, id, name, type, o, w.getX(), w.getY(), w.getPlane(),
                    mf, actions });
        }
        catch (Throwable ignored) { }
    }

    // Scenery name AND action list from a single composition lookup,
    // resolving varbit impostors. Doors, quest-state cave entrances and
    // depleted-vs-live rocks report different things on the base id versus
    // the impostor, so the impostor is what the player actually sees.
    // Impostor results change with game state and are deliberately NOT
    // cached; everything else is, which is what keeps a name or action
    // filter affordable across a full radius scan.
    //
    // Returns { name, pipeJoinedActions }, both possibly empty.
    private String[] objectInfo(int id)
    {
        try
        {
            Integer key    = Integer.valueOf(id);
            String  cached = objNameCache.get(key);
            if (cached != null) return splitCached(cached);

            ObjectComposition comp = client.getObjectDefinition(id);
            if (comp == null) return new String[]{ "", "" };

            boolean morphs = false;
            try { morphs = comp.getImpostorIds() != null; } catch (Throwable ignored) { }
            if (morphs)
            {
                try
                {
                    ObjectComposition imp = comp.getImpostor();
                    if (imp != null) comp = imp;
                }
                catch (Throwable ignored) { }
            }

            String n = comp.getName();
            if (n == null || "null".equals(n)) n = "";

            StringBuilder acts = new StringBuilder();
            try
            {
                String[] a = comp.getActions();
                if (a != null)
                    for (String s : a)
                    {
                        if (s == null || s.isEmpty() || "null".equals(s)) continue;
                        if (acts.length() > 0) acts.append("|");
                        acts.append(s);
                    }
            }
            catch (Throwable ignored) { }

            String actions = acts.toString();
            if (!morphs) objNameCache.put(key, n + "\u0001" + actions);
            return new String[]{ n, actions };
        }
        catch (Throwable t) { return new String[]{ "", "" }; }
    }

    private String[] splitCached(String cached)
    {
        int sep = cached.indexOf('\u0001');
        if (sep < 0) return new String[]{ cached, "" };
        return new String[]{ cached.substring(0, sep), cached.substring(sep + 1) };
    }

    // ---- small shared helpers for the two scans above ----------------------

    private void appendBox(StringBuilder sb, String k, int[] box)
    {
        sb.append(k).append("screen_x=").append(box != null ? box[0] : -1).append("\n");
        sb.append(k).append("screen_y=").append(box != null ? box[1] : -1).append("\n");
        sb.append(k).append("x1=").append(box != null ? box[2] : -1).append("\n");
        sb.append(k).append("y1=").append(box != null ? box[3] : -1).append("\n");
        sb.append(k).append("x2=").append(box != null ? box[4] : -1).append("\n");
        sb.append(k).append("y2=").append(box != null ? box[5] : -1).append("\n");
        sb.append(k).append("click_x1=").append(box != null ? box[6] : -1).append("\n");
        sb.append(k).append("click_y1=").append(box != null ? box[7] : -1).append("\n");
        sb.append(k).append("click_x2=").append(box != null ? box[8] : -1).append("\n");
        sb.append(k).append("click_y2=").append(box != null ? box[9] : -1).append("\n");
    }

    // -----------------------------------------------------------------------
    // Entity filter entries (V2.29), shared by ground items, NPCs and scenery.
    //
    //   Name                          match by name, unlabelled
    //   1613                          match by id, unlabelled
    //   label=Name                    match by name, stable key
    //   label=Name@x:y[:plane]        ...and pinned to a position
    //   label=1613@x:y                id form, pinned
    //
    // Anchoring is what separates two objects that share an id and a name,
    // such as the two mouths of the same tunnel.
    // -----------------------------------------------------------------------
    private static final class EntityFilter
    {
        String  label    = "";     // "" = unlabelled, emitted by index
        String  name     = "";     // lowercase; empty when matching by id or action
        String  action   = "";     // lowercase right-click action, scenery only
        int     id       = -1;     // -1 when matching by name or action
        boolean anchored = false;
        int     ax = 0, ay = 0, ap = -1;
        boolean boxed    = false;                    // @x1:y1-x2:y2 bounds
        int     bx1 = 0, by1 = 0, bx2 = 0, by2 = 0;
        int     count    = 1;      // how many matches this entry may return
        int     radius   = -1;     // -1 = use the global search radius
    }

    private List<EntityFilter> parseEntityFilter(String raw)
    {
        List<EntityFilter> out = new ArrayList<>();
        if (raw == null) return out;

        for (String tok : raw.split("[,;\r\n]+"))
        {
            tok = tok.trim();
            if (tok.isEmpty()) continue;
            try
            {
                EntityFilter f = new EntityFilter();

                int eq = tok.indexOf('=');
                if (eq > 0)
                {
                    String lab = tok.substring(0, eq).trim();
                    // V2.34: "label:N" asks for up to N matches under that
                    // label. The colon is safe here because anchors live
                    // after the '@', which is stripped below.
                    int colon = lab.lastIndexOf(':');
                    if (colon > 0 && colon < lab.length() - 1)
                    {
                        String n = lab.substring(colon + 1).trim();
                        if (n.matches("\\d+"))
                        {
                            f.count = clampInt(Integer.parseInt(n), 1, 12);
                            lab     = lab.substring(0, colon).trim();
                        }
                    }
                    f.label = sanitiseKey(lab);
                    tok     = tok.substring(eq + 1).trim();
                }

                // V2.39: "~R" sets this entry's own search radius.
                int tilde = tok.lastIndexOf('~');
                if (tilde > 0)
                {
                    String r = tok.substring(tilde + 1).trim();
                    if (r.matches("\\d+"))
                    {
                        f.radius = clampInt(Integer.parseInt(r), 1, 52);
                        tok      = tok.substring(0, tilde).trim();
                    }
                }

                int at = tok.indexOf('@');
                if (at >= 0)
                {
                    String anchor = tok.substring(at + 1).trim();
                    tok = tok.substring(0, at).trim();

                    int dash = anchor.indexOf('-');
                    if (dash > 0)
                    {
                        // V2.42: rectangular bounds x1:y1-x2:y2[:plane]
                        String[] l = anchor.substring(0, dash).trim().split(":");
                        String[] r = anchor.substring(dash + 1).trim().split(":");
                        if (l.length >= 2 && r.length >= 2)
                        {
                            int x1 = Integer.parseInt(l[0].trim());
                            int y1 = Integer.parseInt(l[1].trim());
                            int x2 = Integer.parseInt(r[0].trim());
                            int y2 = Integer.parseInt(r[1].trim());
                            f.bx1 = Math.min(x1, x2);   // corners in any order
                            f.by1 = Math.min(y1, y2);
                            f.bx2 = Math.max(x1, x2);
                            f.by2 = Math.max(y1, y2);
                            if (r.length >= 3 && !r[2].trim().isEmpty())
                                f.ap = Integer.parseInt(r[2].trim());
                            f.boxed = true;
                        }
                    }
                    else
                    {
                        String[] a = anchor.split(":");
                        if (a.length >= 2)
                        {
                            f.ax = Integer.parseInt(a[0].trim());
                            f.ay = Integer.parseInt(a[1].trim());
                            if (a.length >= 3 && !a[2].trim().isEmpty())
                                f.ap = Integer.parseInt(a[2].trim());
                            f.anchored = true;
                        }
                    }
                }

                if (tok.isEmpty()) continue;
                if (tok.charAt(0) == '#')
                    f.action = tok.substring(1).trim().toLowerCase();   // #Mine
                else if (tok.matches("\\d+"))
                    f.id = Integer.parseInt(tok);
                else
                    f.name = tok.toLowerCase();                          // "*" = any named

                out.add(f);
            }
            catch (Exception ignored) { }
            if (out.size() >= 24) break;
        }
        return out;
    }

    // Returns the first filter entry this entity satisfies, or null.
    //
    // V2.30: the anchor is tested FIRST, because position is free while a
    // name may cost a composition lookup. Pass an empty name to run an
    // id-only pass; if that returns null, ask needsName() whether resolving
    // the name could still produce a match at this position before paying
    // for it.
    private EntityFilter matchFilter(List<EntityFilter> filters, int id, String name,
                                     int wx, int wy, int plane, int tol)
    {
        return matchFilter(filters, id, name, "", wx, wy, plane, tol, -1, 52);
    }

    // 2.122 - THE NAME RULE, LIFTED OUT SO A CHECKER CAN REACH IT.
    //
    // A TRAILING * IS A PREFIX MATCH, AND IT EXISTS BECAUSE ONE DROP HAS
    // TWELVE NAMES. Josh, 2026-10-21: "just make all clues act the same
    // way." A clue arrives as "Clue scroll (<tier>)", or as
    // "Scroll box (<tier>)" if you already hold one of that tier - six
    // tiers, two spellings, twelve exact names for one thing a module wants.
    //
    // Enumerating those twelve in the consumer would be a LOOKUP TABLE of
    // exactly the kind that rots: the day Jagex adds a seventh tier it
    // matches nothing and says nothing, which is the mislabel-rather-than-
    // fail-loudly trap this repo keeps paying for. "Clue scroll*" cannot rot.
    //
    // IT IS A PREFIX, NEVER A SUBSTRING. A substring match would make "bar"
    // find "Bar dispenser" and quietly widen every filter already written -
    // and widening a filter that already works is the one change nobody
    // would go looking for.
    //
    // Static and package-visible for the same reason as portfolioGeShare:
    // mlmCheck calls the REAL compiled rule rather than a second copy of it.
    static boolean filterNameMatches(String filterName, String lowerName)
    {
        // An unnamed entity matches no name filter, wildcard included. That
        // was the old "wildcards skip unnamed objects" guard.
        if (lowerName == null || lowerName.isEmpty()) return false;
        if (filterName == null) return false;
        if ("*".equals(filterName)) return true;
        if (filterName.length() > 1 && filterName.endsWith("*"))
            return lowerName.startsWith(filterName.substring(0, filterName.length() - 1));
        return lowerName.equals(filterName);
    }

    private EntityFilter matchFilter(List<EntityFilter> filters, int id, String name,
                                     String actions, int wx, int wy, int plane, int tol)
    {
        return matchFilter(filters, id, name, actions, wx, wy, plane, tol, -1, 52);
    }

    // actions is the pipe-joined lowercase action list, or "" when unresolved
    // or not applicable (NPCs and ground items).
    private EntityFilter matchFilter(List<EntityFilter> filters, int id, String name,
                                     String actions, int wx, int wy, int plane, int tol,
                                     int dist, int globalRadius)
    {
        String lower = (name == null) ? "" : name.toLowerCase();
        for (int i = 0; i < filters.size(); i++)
        {
            EntityFilter f = filters.get(i);
            if (!anchorOk(f, wx, wy, plane, tol)) continue;
            if (!radiusOk(f, dist, globalRadius)) continue;

            if (!f.action.isEmpty())
            {
                if (!hasAction(actions, f.action)) continue;
            }
            else if (f.id >= 0)
            {
                if (f.id != id) continue;
            }
            else
            {
                if (!filterNameMatches(f.name, lower)) continue;
            }
            return f;
        }
        return null;
    }

    // Exact match against one entry of a pipe-joined action list, so "Mine"
    // does not accidentally match "Mine-thing".
    private boolean hasAction(String actions, String wanted)
    {
        if (actions == null || actions.isEmpty()) return false;
        int from = 0;
        while (from <= actions.length())
        {
            int bar = actions.indexOf('|', from);
            String part = bar < 0 ? actions.substring(from) : actions.substring(from, bar);
            // V2.32: case-insensitive. The filter is lowercased at parse
            // time but getActions() returns original case ("Mine"), so an
            // exact-case compare here could never match.
            if (part.equalsIgnoreCase(wanted)) return true;
            if (bar < 0) break;
            from = bar + 1;
        }
        return false;
    }

    // An entry only matches inside its own radius. dist < 0 means "distance
    // not known here", which skips the check rather than rejecting.
    private boolean radiusOk(EntityFilter f, int dist, int globalRadius)
    {
        // V2.42: a box already says exactly where matches may be, so the
        // radius is not applied on top of it.
        if (f.boxed) return true;
        if (dist < 0) return true;
        int r = f.radius > 0 ? f.radius : globalRadius;
        return dist <= r;
    }

    // The sweep has to cover the largest radius anyone asked for.
    private int maxFilterRadius(List<EntityFilter> filters, int globalRadius,
                                WorldPoint playerLoc)
    {
        int max = globalRadius;
        for (int i = 0; i < filters.size(); i++)
        {
            EntityFilter f = filters.get(i);
            if (f.radius > max) max = f.radius;

            // V2.42: a bounded entry needs the sweep to reach its far corner,
            // otherwise the box could sit entirely outside the scan.
            if (f.boxed && playerLoc != null)
            {
                int need = Math.max(
                        Math.max(Math.abs(f.bx1 - playerLoc.getX()),
                                 Math.abs(f.bx2 - playerLoc.getX())),
                        Math.max(Math.abs(f.by1 - playerLoc.getY()),
                                 Math.abs(f.by2 - playerLoc.getY())));
                if (need > max) max = need;
            }
        }
        return clampInt(max, 1, 52);
    }

    private boolean anchorOk(EntityFilter f, int wx, int wy, int plane, int tol)
    {
        // V2.42: a box is an exact bound, so no tolerance is applied to it —
        // the point anchor keeps its tolerance because a multi-tile object
        // reports its base tile rather than the tile you would aim at.
        if (f.boxed)
        {
            if (f.ap >= 0 && f.ap != plane) return false;
            return wx >= f.bx1 && wx <= f.bx2 && wy >= f.by1 && wy <= f.by2;
        }
        if (!f.anchored) return true;
        if (f.ap >= 0 && f.ap != plane) return false;
        return Math.abs(wx - f.ax) <= tol && Math.abs(wy - f.ay) <= tol;
    }

    // Would resolving this entity's name let any filter match here? Used to
    // avoid composition lookups that cannot possibly pay off.
    private boolean needsName(List<EntityFilter> filters, int wx, int wy, int plane, int tol)
    {
        return needsName(filters, wx, wy, plane, tol, -1, 52);
    }

    private boolean needsName(List<EntityFilter> filters, int wx, int wy, int plane, int tol,
                              int dist, int globalRadius)
    {
        for (int i = 0; i < filters.size(); i++)
        {
            EntityFilter f = filters.get(i);
            // Action filters need the composition too, so they count here.
            if (f.id >= 0 && f.action.isEmpty()) continue;
            if (!radiusOk(f, dist, globalRadius)) continue;
            if (anchorOk(f, wx, wy, plane, tol)) return true;
        }
        return false;
    }

    // Builds the emission order: every labelled filter entry first, in config
    // order, each paired with its nearest match or null; then the unlabelled
    // matches nearest first, capped. Entries are Object[]{ keySuffix, match }.
    //
    // "found" must be sorted nearest first and carry its filter label at
    // index labelIdx.
    //
    // V2.34: "found" carries the EntityFilter that matched at labelIdx, not
    // just its label, so results can be attributed back to their entry.
    //
    // Labelled entries come first in config order, each taking up to its
    // count, and are exempt from max. Unlabelled entries are then allocated
    // ROUND ROBIN — one each, then a second each, and so on — so a distant
    // filter is never starved by a nearer one flooding the cap.
    private List<Object[]> selectResults(List<EntityFilter> filters, List<Object[]> found,
                                         int labelIdx, int max)
    {
        List<Object[]> out  = new ArrayList<>();
        List<String>   done = new ArrayList<>();

        // ---- labelled ----
        for (int i = 0; i < filters.size(); i++)
        {
            EntityFilter f = filters.get(i);
            if (f.label.isEmpty() || done.contains(f.label)) continue;
            done.add(f.label);

            List<Object[]> mine = matchesFor(found, labelIdx, f);
            if (f.count <= 1)
            {
                out.add(new Object[]{ f.label, mine.isEmpty() ? null : mine.get(0) });
            }
            else
            {
                for (int n = 0; n < f.count; n++)
                    out.add(new Object[]{ f.label + "_" + n,
                            n < mine.size() ? mine.get(n) : null });
            }
        }

        // ---- unlabelled, round robin ----
        List<List<Object[]>> pools = new ArrayList<>();
        for (int i = 0; i < filters.size(); i++)
        {
            EntityFilter f = filters.get(i);
            if (!f.label.isEmpty()) continue;
            pools.add(matchesFor(found, labelIdx, f));
        }

        int idx = 0, round = 0;
        boolean any = true;
        while (idx < max && any)
        {
            any = false;
            for (int p = 0; p < pools.size() && idx < max; p++)
            {
                List<Object[]> pool = pools.get(p);
                if (round >= pool.size()) continue;
                out.add(new Object[]{ Integer.toString(idx), pool.get(round) });
                idx++;
                any = true;
            }
            round++;
        }
        return out;
    }

    // All results attributed to one filter entry, preserving the nearest
    // first ordering of the source list.
    private List<Object[]> matchesFor(List<Object[]> found, int labelIdx, EntityFilter f)
    {
        List<Object[]> out = new ArrayList<>();
        for (int j = 0; j < found.size(); j++)
            if (found.get(j)[labelIdx] == f) out.add(found.get(j));
        return out;
    }

    // Emits <prefix>_<label>_count for every counted label, so a consumer
    // knows how many slots to read before reading them.
    private void appendLabelCounts(StringBuilder sb, String prefix, List<EntityFilter> filters)
    {
        List<String> done = new ArrayList<>();
        for (int i = 0; i < filters.size(); i++)
        {
            EntityFilter f = filters.get(i);
            if (f.label.isEmpty() || f.count <= 1 || done.contains(f.label)) continue;
            done.add(f.label);
            sb.append(prefix).append("_").append(f.label).append("_count=")
              .append(f.count).append("\n");
        }
    }

    private int anchorTolerance()
    {
        try { return clampInt(config.objectAnchorTolerance(), 0, 10); }
        catch (Throwable t) { return 2; }
    }

    // 2.63 - is this id a bank placeholder rather than a real item?
    // getPlaceholderTemplateId() is -1 on a real item and the template id
    // on a placeholder. Verified present in runelite-api 1.12.35 with
    // javap; an absent method would compile away to nothing useful.
    // Fails CLOSED - an unreadable composition is treated as a real item,
    // so a lookup failure can never silently zero a genuine count.
    private boolean isBankPlaceholder(int id)
    {
        try
        {
            if (itemManager == null) return false;
            return itemManager.getItemComposition(id).getPlaceholderTemplateId() > -1;
        }
        catch (Throwable t) { return false; }
    }

    private String safeItemName(int id)
    {
        try
        {
            if (itemManager == null) return "";
            String n = itemManager.getItemComposition(id).getName();
            return n == null ? "" : n;
        }
        catch (Throwable t) { return ""; }
    }

    private int npcDist(WorldPoint player, NPC n)
    {
        try
        {
            if (player == null || n == null) return Integer.MAX_VALUE;
            WorldPoint w = n.getWorldLocation();
            if (w == null) return Integer.MAX_VALUE;
            int dx = w.getX() - player.getX();
            int dy = w.getY() - player.getY();
            return dx * dx + dy * dy;
        }
        catch (Throwable t) { return Integer.MAX_VALUE; }
    }

    private int clampInt(int v, int lo, int hi)
    {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private interface IntSupplierX { int get(); }

    private int safeInt(IntSupplierX s)
    {
        try { return s.get(); } catch (Throwable t) { return -1; }
    }

    private int safeNpcId(NPC n)
    {
        try { return n.getId(); } catch (Throwable t) { return -1; }
    }

    private int safeNpcIndex(NPC n)
    {
        try { return n.getIndex(); } catch (Throwable t) { return -1; }
    }

    private boolean safeInteracting(NPC n)
    {
        try { return n.getInteracting() != null; } catch (Throwable t) { return false; }
    }

    // -----------------------------------------------------------------------
    // Cluster area -> one clickable box.
    //
    // A rectangular world area projects to a quadrilateral, not a rectangle,
    // so the union of its tiles' bounding boxes would once again cover ground
    // that is not part of the area. Instead we collect the vertices of every
    // tile polygon in the area, take their convex hull — which is the
    // projected outline of the area itself — and inscribe a box in that.
    //
    // The hull is taken over every tile rather than just the four corner
    // tiles because ground height varies per tile, so a rise in the middle
    // can project outside the quad its corners describe.
    //
    // Returns { state, box } with box laid out exactly as resolveTile():
    // { centreX, centreY, x1, y1, x2, y2, clickX1, clickY1, clickX2, clickY2 }.
    // -----------------------------------------------------------------------
    private Object[] resolveCluster(WorldView wv, int wx1, int wy1, int wx2, int wy2,
                                    int plane, boolean canvasOk,
                                    int ox, int oy, double dsx, double dsy,
                                    int[] tileCounts, Rectangle clip)
    {
        Tile[][][] tiles;
        try { tiles = wv.getScene().getTiles(); }
        catch (Throwable t) { return new Object[]{ "no_scene", null }; }
        if (tiles == null || plane < 0 || plane >= tiles.length)
            return new Object[]{ "offscene", null };

        List<int[]> pts    = new ArrayList<>();
        int total = 0, inScene = 0, visible = 0;
        // V2.26: anchor on the centroid of the tile centres that are actually
        // on screen, so a cluster hanging half off the edge still anchors
        // somewhere valid instead of at an off-window hull centroid.
        long anchorSumX = 0, anchorSumY = 0;
        int  anchorCount = 0;

        for (int wx = wx1; wx <= wx2; wx++)
        {
            for (int wy = wy1; wy <= wy2; wy++)
            {
                total++;
                int sx = wx - wv.getBaseX();
                int sy = wy - wv.getBaseY();
                if (sx < 0 || sx >= tiles[plane].length)     continue;
                if (sy < 0 || sy >= tiles[plane][sx].length) continue;
                inScene++;

                Tile t = tiles[plane][sx][sy];
                if (t == null) continue;
                LocalPoint lp = t.getLocalLocation();
                if (lp == null) continue;

                Polygon poly = Perspective.getCanvasTilePoly(client, lp);
                if (poly == null || poly.npoints < 3) continue;

                // V2.26: skip tiles that project entirely off screen. Without
                // this they would drag the hull outside the window.
                if (clip != null && !poly.intersects(clip)) continue;

                visible++;
                for (int i = 0; i < poly.npoints; i++)
                    pts.add(new int[]{ poly.xpoints[i], poly.ypoints[i] });

                net.runelite.api.Point tc = Perspective.localToCanvas(client, lp, plane);
                if (tc != null && (clip == null || clip.contains(tc.getX(), tc.getY())))
                {
                    anchorSumX += tc.getX();
                    anchorSumY += tc.getY();
                    anchorCount++;
                }
            }
        }

        tileCounts[0] = total;
        tileCounts[1] = visible;

        if (visible == 0)
            return new Object[]{ inScene == 0 ? "offscene" : "offscreen", null };
        if (!canvasOk)
            return new Object[]{ "no_canvas", null };

        Polygon hull = convexHull(pts);
        if (hull == null || hull.npoints < 3) return new Object[]{ "offscreen", null };

        Rectangle r = hull.getBounds();

        // Anchor: prefer the centroid of the on-screen tile centres (V2.26),
        // falling back to the hull's vertex centroid, which is guaranteed
        // interior for a convex polygon.
        int cx, cy;
        if (anchorCount > 0)
        {
            cx = (int) (anchorSumX / anchorCount);
            cy = (int) (anchorSumY / anchorCount);
        }
        else
        {
            long ax = 0, ay = 0;
            for (int i = 0; i < hull.npoints; i++) { ax += hull.xpoints[i]; ay += hull.ypoints[i]; }
            cx = (int) (ax / hull.npoints);
            cy = (int) (ay / hull.npoints);
        }

        int[] inner = inscribedBox(hull, cx, cy, r, clip);

        int[] box = new int[]{
                (int) ((ox + cx)                  * dsx),
                (int) ((oy + cy)                  * dsy),
                (int) ((ox + r.x)                 * dsx),
                (int) ((oy + r.y)                 * dsy),
                (int) ((ox + r.x + r.width)       * dsx),
                (int) ((oy + r.y + r.height)      * dsy),
                inner != null ? (int) ((ox + inner[0]) * dsx) : -1,
                inner != null ? (int) ((oy + inner[1]) * dsy) : -1,
                inner != null ? (int) ((ox + inner[2]) * dsx) : -1,
                inner != null ? (int) ((oy + inner[3]) * dsy) : -1
        };
        return new Object[]{ visible == total ? "ok" : "partial", box };
    }

    // -----------------------------------------------------------------------
    // Convex hull (Andrew's monotone chain). Input is canvas-space points,
    // output the enclosing polygon. O(n log n), and n is at most four times
    // the cluster tile count.
    // -----------------------------------------------------------------------
    private Polygon convexHull(List<int[]> pts)
    {
        if (pts == null || pts.size() < 3) return null;

        int[][] a = pts.toArray(new int[0][]);
        java.util.Arrays.sort(a, (p, q) -> p[0] != q[0] ? Integer.compare(p[0], q[0])
                                                        : Integer.compare(p[1], q[1]));
        int n = a.length;
        int[][] h = new int[2 * n][];
        int k = 0;

        for (int i = 0; i < n; i++)
        {
            while (k >= 2 && cross(h[k - 2], h[k - 1], a[i]) <= 0) k--;
            h[k++] = a[i];
        }
        int lower = k + 1;
        for (int i = n - 2; i >= 0; i--)
        {
            while (k >= lower && cross(h[k - 2], h[k - 1], a[i]) <= 0) k--;
            h[k++] = a[i];
        }

        int count = Math.max(0, k - 1);
        if (count < 3) return null;

        Polygon p = new Polygon();
        for (int i = 0; i < count; i++) p.addPoint(h[i][0], h[i][1]);
        return p;
    }

    private long cross(int[] o, int[] a, int[] b)
    {
        return (long) (a[0] - o[0]) * (b[1] - o[1]) - (long) (a[1] - o[1]) * (b[0] - o[0]);
    }

    // -----------------------------------------------------------------------
    // Largest axis-aligned rectangle inscribed in the tile polygon.
    //
    // A tile renders as a squashed diamond, and a diamond covers only half of
    // its own bounding box — so sampling the bounding box puts roughly half of
    // all clicks on a neighbouring tile. This returns a box every point of
    // which is on the tile, so the consumer can sample it naively.
    //
    // Binary search on a scale factor rather than the closed form for a
    // symmetric rhombus, because sloped ground projects tiles as irregular
    // quads where the closed form is wrong. 14 iterations is far past pixel
    // resolution and costs 56 Polygon.contains() calls, which is nothing at
    // one tick per waypoint.
    //
    // Coordinates in and out are canvas space.
    // -----------------------------------------------------------------------
    private int[] inscribedBox(Shape poly, int cx, int cy, Rectangle bounds, Rectangle clip)
    {
        if (poly == null || bounds == null) return null;
        if (!poly.contains(cx, cy)) return null;   // centre outside = degenerate
        // V2.26: an anchor outside the viewport can never yield a safe box.
        if (clip != null && !clip.contains(cx, cy)) return null;

        double halfW = bounds.width  / 2.0;
        double halfH = bounds.height / 2.0;
        if (halfW < 2 || halfH < 2) return null;   // too small on screen to matter

        double lo = 0.0, hi = 1.0;
        for (int i = 0; i < 14; i++)
        {
            double mid = (lo + hi) / 2.0;
            double w   = halfW * mid;
            double h   = halfH * mid;
            boolean fits = poly.contains(cx - w, cy - h)
                        && poly.contains(cx + w, cy - h)
                        && poly.contains(cx - w, cy + h)
                        && poly.contains(cx + w, cy + h)
                        // V2.28: edge midpoints too. Object clickboxes are
                        // composite shapes and may be non-convex, where four
                        // corners inside does not imply the box is inside.
                        // Redundant but harmless for convex shapes.
                        && poly.contains(cx,     cy - h)
                        && poly.contains(cx,     cy + h)
                        && poly.contains(cx - w, cy)
                        && poly.contains(cx + w, cy);
            // V2.26: and it must stay on screen. Both shapes are convex, so
            // testing the four corners is sufficient for each.
            if (fits && clip != null)
                fits = clip.contains(cx - w, cy - h) && clip.contains(cx + w, cy + h);
            if (fits) lo = mid; else hi = mid;
        }

        double w = halfW * lo;
        double h = halfH * lo;
        if (w < 1.0 || h < 1.0) return null;

        return new int[]{
                (int) Math.round(cx - w), (int) Math.round(cy - h),
                (int) Math.round(cx + w), (int) Math.round(cy + h)
        };
    }

    // -----------------------------------------------------------------------
    // Where a tile lies relative to the player and the current camera facing.
    //
    // Emitted for every waypoint whatever its state, because this is exactly
    // what an offscreen or offscene tile needs to report: it cannot be
    // projected, but its world position is known, so "which way do I turn"
    // always has an answer.
    //
    // Yaw convention matches compass_degrees: 0-2047, 0 = north, clockwise.
    // Returns { distTiles, bearingDeg, relBearingDeg, direction }.
    // -----------------------------------------------------------------------
    private Object[] bearingTo(WorldPoint player, int wx, int wy, int cameraYaw)
    {
        if (player == null) return new Object[]{ -1, -1, -999, "UNKNOWN" };

        int dx = wx - player.getX();          // +east
        int dy = wy - player.getY();          // +north
        int dist = (int) Math.round(Math.sqrt((double) dx * dx + (double) dy * dy));

        if (dx == 0 && dy == 0)
            return new Object[]{ 0, -1, 0, "HERE" };

        // atan2(east, north) gives 0 = due north, increasing clockwise.
        double bearing = Math.toDegrees(Math.atan2(dx, dy));
        if (bearing < 0) bearing += 360.0;

        double camDeg = (cameraYaw / 2048.0) * 360.0;
        double rel    = bearing - camDeg;
        while (rel > 180.0)  rel -= 360.0;
        while (rel < -180.0) rel += 360.0;

        String dir;
        double a = Math.abs(rel);
        if (a <= 30.0)       dir = "AHEAD";
        else if (a >= 150.0) dir = "BEHIND";
        else                 dir = rel > 0 ? "RIGHT" : "LEFT";

        return new Object[]{ dist, (int) Math.round(bearing), (int) Math.round(rel), dir };
    }

    // -----------------------------------------------------------------------
    // Tile under the mouse. Scans the current plane testing canvas tile
    // polygons, exactly as the world-location plugin does — deliberately not
    // getSelectedSceneTile(), which is the last right-clicked tile unless a
    // plugin drives setMouseCanvasHoverPosition() every frame.
    //
    // The centre-point reject keeps this cheap: localToCanvas is one
    // projection and returns null for anything off screen, so only tiles
    // within ~96px of the cursor ever build a polygon.
    //
    // Returns { worldX, worldY, plane, canvasX, canvasY } or null.
    // -----------------------------------------------------------------------
    private int[] findHoverTile(WorldView wv, int mouseX, int mouseY)
    {
        if (mouseX < 0 || mouseY < 0) return null;

        // Mouse must be inside the 3D viewport — over the inventory, chat or
        // any open interface there is no hovered tile, and reporting the tile
        // that happens to sit behind the UI would be worse than reporting none.
        try
        {
            int vx = client.getViewportXOffset();
            int vy = client.getViewportYOffset();
            int vw = client.getViewportWidth();
            int vh = client.getViewportHeight();
            if (vw > 0 && vh > 0
                    && (mouseX < vx || mouseY < vy || mouseX > vx + vw || mouseY > vy + vh))
                return null;
        }
        catch (Throwable ignored) { }

        int plane = wv.getPlane();
        Tile[][][] tiles;
        try { tiles = wv.getScene().getTiles(); }
        catch (Throwable t) { return null; }
        if (tiles == null || plane < 0 || plane >= tiles.length) return null;

        for (int x = 0; x < tiles[plane].length; x++)
        {
            for (int y = 0; y < tiles[plane][x].length; y++)
            {
                Tile t = tiles[plane][x][y];
                if (t == null) continue;

                LocalPoint lp = t.getLocalLocation();
                if (lp == null) continue;

                net.runelite.api.Point c = Perspective.localToCanvas(client, lp, plane);
                if (c == null) continue;
                if (Math.abs(c.getX() - mouseX) > 96 || Math.abs(c.getY() - mouseY) > 96) continue;

                Polygon poly = Perspective.getCanvasTilePoly(client, lp);
                if (poly == null || !poly.contains(mouseX, mouseY)) continue;

                WorldPoint wpt = t.getWorldLocation();
                if (wpt == null) continue;
                return new int[]{ wpt.getX(), wpt.getY(), wpt.getPlane(), c.getX(), c.getY() };
            }
        }
        return null;
    }

    // -----------------------------------------------------------------------
    // NPC aggression timer.
    //
    // The server remembers two tiles. Moving more than 10 steps from BOTH
    // shifts the older tile under you and restarts the 10 minute timer. The
    // client is never told where those tiles are, so — as the RuneLite wiki
    // spells out — the only way to learn them is to observe a move that must
    // have reset them: a jump far enough that both old anchors are guaranteed
    // out of range. A jump greater than 2x the 10 tile radius from the last
    // known position satisfies that regardless of where the anchors sat.
    //
    // Until such a jump is seen we report UNKNOWN. A wrong countdown is worse
    // than no countdown for anything that acts on it.
    // -----------------------------------------------------------------------
    private void updateAggroTimer()
    {
        try { if (!config.aggroTimerEnabled()) { aggroReset(); return; } }
        catch (Throwable ignored) { }

        if (client.getLocalPlayer() == null) return;
        WorldPoint p = client.getLocalPlayer().getWorldLocation();
        if (p == null) return;

        long now = System.currentTimeMillis();

        if (aggroLastLoc == null)
        {
            // First tick after login: position known, anchors are not.
            aggroLastLoc = p;
            return;
        }

        boolean jumped = p.getPlane() != aggroLastLoc.getPlane()
                || chebyshev(aggroLastLoc, p) > AGGRO_SAFE_RADIUS * 2;

        if (jumped)
        {
            aggroAnchorA = p;
            aggroAnchorB = p;
            aggroStartMs = now;
            aggroKnown   = true;
        }
        else if (aggroKnown)
        {
            boolean nearA = inAggroRange(aggroAnchorA, p);
            boolean nearB = inAggroRange(aggroAnchorB, p);
            if (!nearA && !nearB)
            {
                aggroAnchorA = aggroAnchorB;   // oldest tile moves under us
                aggroAnchorB = p;
                aggroStartMs = now;
            }
        }

        aggroLastLoc = p;
    }

    private boolean inAggroRange(WorldPoint anchor, WorldPoint p)
    {
        if (anchor == null) return false;
        if (anchor.getPlane() != p.getPlane()) return false;
        return chebyshev(anchor, p) <= AGGRO_SAFE_RADIUS;
    }

    private int chebyshev(WorldPoint a, WorldPoint b)
    {
        return Math.max(Math.abs(a.getX() - b.getX()), Math.abs(a.getY() - b.getY()));
    }

    private void aggroReset()
    {
        aggroAnchorA = null;
        aggroAnchorB = null;
        aggroLastLoc = null;
        aggroStartMs = 0;
        aggroKnown   = false;
        aggroSawRlTimer = false;
    }

    private void writeIdle()
    {
        writeRaw(baseIdleHeader()
                + buildSlotState()
                + buildInventoryState()
                + idleFields());
    }

    private void writeLoggedOut()
    {
        writeRaw(baseIdleHeader()
                + buildSlotState()
                + buildInventoryState()
                + "action_required=false\naction=logged_out\npending_actions=\n"
                + "copilot_status=not_found\n"
                + "item_name=\nitem_id=\noffer_type=\ntarget_price=\ntarget_quantity=\nis_dump_alert=false\n"
                + "x1=0\ny1=0\nx2=0\ny2=0\n"
                + "action2=\nx1_2=0\ny1_2=0\nx2_2=0\ny2_2=0\n");
    }

    private void writeError(String reason)
    {
        writeRaw(baseIdleHeader()
                + buildSlotState()
                + buildInventoryState()
                + "action_required=false\naction=" + reason + "\npending_actions=\n"
                + "copilot_status=not_found\n"
                + "x1=0\ny1=0\nx2=0\ny2=0\n"
                + "action2=\nx1_2=0\ny1_2=0\nx2_2=0\ny2_2=0\n");
    }

    private void writeRaw(String content)
    {
        // Plugin v2.13 — Build the body once and publish it to the HTTP
        // server's in-memory string FIRST. This happens before the file
        // output gate so the /state endpoint stays current even when file
        // output is disabled, and the volatile write means the HTTP thread
        // always sees a complete buffer.
        String body = content + bondTracker.buildFileBlock();
        latestState = body;

        if (!config.fileOutputEnabled()) return;

        String folder = config.outputFolder();
        if (!folder.endsWith("\\") && !folder.endsWith("/"))
            folder += "\\";

        try
        {
            java.io.File dir = new java.io.File(folder);
            if (!dir.exists()) dir.mkdirs();
        }
        catch (Exception e)
        {
            log.warn("GEVisualAid could not create folder: {}", e.getMessage());
        }

        // Plugin v2.15 — Single-file output. Always write the one generic
        // ge_visual_aid.txt regardless of login state. The v2.2 account-
        // prefixed file (e.g. Gump12_ge_visual_aid.txt) and the logged-out
        // dual-write are removed: consumers now monitor exactly one path
        // that is always current, eliminating the stale-named-file class of
        // bugs (named file frozen at the pre-logout snapshot). The HTTP
        // endpoint already serves this same body from latestState above.
        writeOne(folder + "ge_visual_aid.txt", body);
    }

    private void writeOne(String path, String body)
    {
        try (FileWriter fw = new FileWriter(path, false))
        {
            fw.write(body);
        }
        catch (IOException e)
        {
            log.warn("GEVisualAid write error for {}: {}", path, e.getMessage());
        }
    }

    // -----------------------------------------------------------------------
    // HTTP server (Plugin v2.13)
    // Serves GET http://127.0.0.1:<port>/state as plain text — the exact
    // same payload written to the .txt. The response is built from the
    // volatile latestState string published by writeRaw, so the HTTP thread
    // never reads a partially written buffer and there is no file-read race.
    // -----------------------------------------------------------------------
    private void startHttpServer()
    {
        if (!config.httpServerEnabled())
        {
            log.info("GEVisualAid HTTP server disabled in config");
            return;
        }
        try
        {
            int port = config.httpServerPort();
            httpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
            httpServer.createContext("/state", this::handleStateRequest);
            httpServer.createContext("/path",  this::handlePathRequest);
            httpServer.createContext("/filter", this::handleFilterRequest);
            httpServer.createContext("/config", this::handleConfigRequest);   // 2.79
            httpServer.createContext("/widgets", this::handleWidgetsRequest); // 2.81
            httpServer.createContext("/tick",   this::handleTickRequest);     // 2.85
            httpServer.createContext("/motherlode", this::handleMotherlodeRequest); // 2.87
            httpServer.createContext("/timers", this::handleTimersRequest);    // 2.123
            httpServer.createContext("/geoffer", this::handleGeOfferRequest); // 2.102
            httpServer.createContext("/attack", this::handleAttackRequest);  // 2.129
            httpServer.createContext("/slayer",  this::handleSlayerRequest);  // 2.108
            httpServer.createContext("/widgettree", this::handleWidgetTreeRequest); // 2.109
            httpServer.createContext("/item",    this::handleItemRequest);     // 2.110
            httpServer.createContext("/loadout", this::handleLoadoutRequest);   // 2.95
            httpServer.createContext("/hop",    this::handleHopRequest);
            httpServer.createContext("/agility", this::handleAgilityRequest);
            httpServer.createContext("/plugin",  this::handlePluginRequest);
            // 2.73: one thread, so two plugin actions can never overlap,
            // and a daemon so it cannot hold the client open on exit.
            pluginExec = Executors.newSingleThreadExecutor(r ->
            {
                Thread t = new Thread(r, "GEVisualAid-PluginCtl");
                t.setDaemon(true);
                return t;
            });
            httpServer.setExecutor(Executors.newSingleThreadExecutor(r ->
            {
                Thread t = new Thread(r, "GEVisualAid-HTTP");
                t.setDaemon(true);
                return t;
            }));
            httpServer.start();
            log.info("GEVisualAid v2.13 HTTP server started on http://127.0.0.1:{}/state", port);
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid could not start HTTP server: {}", t.getMessage());
            httpServer = null;
        }
    }

    private void stopHttpServer()
    {
        try
        {
            if (pluginExec != null)
            {
                pluginExec.shutdownNow();
                pluginExec = null;
            }
        }
        catch (Throwable ignored) { }
        try
        {
            if (httpServer != null)
            {
                httpServer.stop(0);
                httpServer = null;
                log.info("GEVisualAid HTTP server stopped");
            }
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid HTTP server stop error: {}", t.getMessage());
        }
    }

    private void handleStateRequest(HttpExchange ex)
    {
        try
        {
            byte[] out = latestState.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
            ex.getResponseHeaders().set("Cache-Control", "no-cache, no-store, must-revalidate");
            ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
            ex.sendResponseHeaders(200, out.length);
            try (OutputStream os = ex.getResponseBody())
            {
                os.write(out);
            }
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid HTTP request error: {}", t.getMessage());
        }
        finally
        {
            ex.close();
        }
    }

    // -----------------------------------------------------------------------
    // 2.85 - /tick : the game clock, and nothing else.
    //
    // /state carries the same tick numbers, and /state is tens of kilobytes.
    // A prayer flick reads this every 20ms, so it gets its own door: ~300
    // bytes, two volatile reads and one short lock, no client-thread work at
    // all. The same reason /widgets exists - the data was already in /state
    // and unusable at the rate its consumer needed it.
    //
    // tick_age_ms is computed HERE, at request time. That is the only place it
    // can be honest: /state is a string built once a tick and cached, so any
    // age baked into it reads as fresh forever.
    //
    // EVERY WAY OF HAVING NO USABLE TICK NAMES WHICH WAY IT IS, because they
    // need different repairs and they all look identical as a missing number:
    //
    //   no_tick_yet  the plugin has not seen a tick since it started - it was
    //                enabled at the login screen, or has just been restarted
    //   offline      the client is not LOGGED_IN, so GameTick has stopped
    //                firing (2.3/2.4). Nothing is wrong. Log in.
    //   stale        logged in and the ticks are NOT arriving: lag, a loading
    //                screen, or a hung client. Nothing this plugin can fix,
    //                but the consumer must stop trusting the number.
    //   live         a tick arrived within the last three ticks.
    //
    // tick_intervals is the raw history, deliberately, not just the summary.
    // It is what lets a consumer measure the SERVER's own jitter - the floor
    // nothing can beat - separately from the jitter its own polling adds. Min,
    // max and mean are for a person reading this in a browser.

    // -----------------------------------------------------------------------
    // 2.95: GET /loadout — what you are wearing, and what you are carrying
    // that COULD be worn, grouped by the slot it would occupy.
    //
    // Josh, 2026-09-13: "currently i fill out manually the ini for the gear
    // swaps ... is there a more efficiant way ... so that it can identify that
    // i have say three head items in my setup".
    //
    // The gear-swap INI is hand-typed item names. Everything needed to offer a
    // pick-list instead was already in the client and published nowhere: the
    // WORN side exists in the ticker's equipmentMap, but the inventory side has
    // no slot information at all, so "which of these is a helmet" could not be
    // answered and the list could not be grouped.
    //
    // NO LOOKUP TABLE, and that is why this lives here rather than in the
    // ticker. ItemManager.getItemStats(id) gives isEquipable(), the slot and
    // isTwoHanded() straight from the game's own item data, so a new item works
    // the day it is released. The ticker resolves names from a HARDCODED_NAMES
    // map its own comment says "kept having to grow by hand" - 145 entries and
    // counting. ItemComposition never needs feeding.
    //
    // TWO-HANDED IS PUBLISHED because a loadout that swaps to a 2h weapon
    // empties the shield slot, and a swap list built without knowing that
    // produces a set which cannot be worn together.
    private static final String[] EQUIP_SLOT_NAMES = {
        "HEAD", "CAPE", "AMULET", "WEAPON", "BODY", "SHIELD", "UNKNOWN",
        "LEGS", "HAIR", "GLOVES", "BOOTS", "JAW", "RING", "AMMO"
    };

    private String equipSlotName(int slot)
    {
        return (slot >= 0 && slot < EQUIP_SLOT_NAMES.length) ? EQUIP_SLOT_NAMES[slot] : "SLOT" + slot;
    }

    // 2.96: BUILT ON THE CLIENT THREAD, SERVED FROM A CACHE.
    // 2.95 read the item containers inside the HTTP handler and got
    // loadout_state=no_containers every time, on a client that was logged in
    // with a full inventory. getItemContainer answers null off the client
    // thread — the rule is in this repo's own CLAUDE.md, and /state has worked
    // this way since 2.4. The endpoint now serves a string built where the
    // containers are legible, exactly as sceneStateBlock and mlmReportBlock do.
    //
    // Rebuilt on ItemContainerChanged for the inventory and the worn slots,
    // which is every moment either can differ, plus a one-shot seed per login
    // for the case where the plugin starts mid-session and nothing moves.
    private volatile String loadoutBlock = "loadout_state=no_reading_yet\n";
    private boolean loadoutSeeded = false;

    private void rebuildLoadout()
    {
        StringBuilder r = new StringBuilder(2048);
        try
        {
            boolean online;
            try { online = client.getGameState() == GameState.LOGGED_IN; }
            catch (Throwable t) { online = false; }
            r.append("loadout_online=").append(online).append("\n");
            if (!online)
            {
                // Named, not blank: "logged out" and "logged in with nothing
                // readable" are different repairs and identical as an empty list.
                r.append("loadout_state=offline\n");
                loadoutBlock = r.toString();
                return;
            }

            ItemContainer worn = null, inv = null;
            try { worn = client.getItemContainer(InventoryID.WORN); } catch (Throwable ignored) { }
            try { inv  = client.getItemContainer(InventoryID.INV); } catch (Throwable ignored) { }
            if (worn == null && inv == null)
            {
                r.append("loadout_state=no_containers\n");
                loadoutBlock = r.toString();
                return;
            }
            r.append("loadout_state=ok\n");

            int wornN = 0;
            if (worn != null)
            {
                Item[] items = worn.getItems();
                for (int i = 0; i < items.length; i++)
                {
                    Item it = items[i];
                    if (it == null || it.getId() <= 0) continue;
                    String nm = "";
                    try { nm = itemManager.getItemComposition(it.getId()).getName(); }
                    catch (Throwable ignored) { }
                    String k = "worn_" + equipSlotName(i) + "_";
                    r.append(k).append("id=").append(it.getId()).append("\n");
                    r.append(k).append("name=").append(nm).append("\n");
                    wornN++;
                }
            }
            r.append("worn_count=").append(wornN).append("\n");

            // Inventory in its own order, each row carrying the slot it WOULD
            // occupy. The swap clicks a position, so the index is the useful
            // identity; grouping is the reader's job and it now has a key.
            int invN = 0, equipN = 0;
            java.util.Map<String, Integer> perSlot = new java.util.LinkedHashMap<>();
            if (inv != null)
            {
                Item[] items = inv.getItems();
                for (int i = 0; i < items.length; i++)
                {
                    Item it = items[i];
                    if (it == null || it.getId() <= 0) continue;
                    invN++;
                    String nm = "";
                    try { nm = itemManager.getItemComposition(it.getId()).getName(); }
                    catch (Throwable ignored) { }
                    String slotName = "-";
                    boolean twoH = false;
                    try
                    {
                        ItemStats st = itemManager.getItemStats(it.getId());
                        if (st != null && st.isEquipable() && st.getEquipment() != null)
                        {
                            slotName = equipSlotName(st.getEquipment().getSlot());
                            twoH     = st.getEquipment().isTwoHanded();
                        }
                    }
                    catch (Throwable ignored) { }
                    String k = "inv_" + (i + 1) + "_";
                    r.append(k).append("id=").append(it.getId()).append("\n");
                    r.append(k).append("name=").append(nm).append("\n");
                    r.append(k).append("qty=").append(it.getQuantity()).append("\n");
                    r.append(k).append("equip=").append(slotName).append("\n");
                    r.append(k).append("two_handed=").append(twoH).append("\n");
                    if (!"-".equals(slotName))
                    {
                        equipN++;
                        perSlot.merge(slotName, 1, Integer::sum);
                    }
                }
            }
            r.append("inv_count=").append(invN).append("\n");
            r.append("inv_equippable=").append(equipN).append("\n");
            // The per-slot count up front, so a reader knows how many there are
            // before walking the rows - same contract as npc_<label>_count.
            for (java.util.Map.Entry<String, Integer> e : perSlot.entrySet())
                r.append("slot_").append(e.getKey()).append("_count=").append(e.getValue()).append("\n");

            loadoutBlock = r.toString();
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid loadout rebuild error: {}", t.getMessage());
            loadoutBlock = "loadout_state=error\n";
        }
    }

    // 2.102 - `/geoffer`: FIND WHERE THE OFFER PRICE ACTUALLY LIVES.
    //
    // 2.100 and 2.101 both guessed, from Flipping Copilot's source, that the
    // price is varp 1043. It reads, it does not throw any more, and it is
    // still WRONG: with 5006 typed into the box the resolve stayed on
    // `set_price` instead of moving to `confirm`, so the number coming back
    // is not the number on screen. Two guesses is enough - this measures it.
    //
    // THE TRICK IS THAT WE ALREADY KNOW THE ANSWER. Copilot suggests a price,
    // Josh types exactly that price, and `getVarps()` is a plain int array -
    // so scanning every varp for the suggested value names the varp that
    // holds it, live, with no cache dump and no guessing. The same scan runs
    // over `getVarpsLong()` for when the price does widen. Several varps can
    // hold the same number by coincidence, which is why the dump lists ALL of
    // them and the offer container's text beside it rather than picking one.
    //
    // Built on the CLIENT THREAD in onGameTick like /loadout (2.96) - widgets
    // and varps are client-thread state and this is served to an HTTP thread.
    // It only builds while the offer screen is open, so it costs nothing the
    // rest of the time.
    //
    // This is a DIAGNOSTIC, not a mechanism: matching on value is how you
    // find the varp once, not how you read it every tick.
    private volatile String geOfferDump = "geoffer_state=no_reading_yet\n";

    // 2.102: the suggested price as of the last resolve, for the /geoffer
    // varp scan. A diagnostic hand-off, not state anything acts on.
    private volatile long lastSuggestedPrice = -1;

    // 2.102: same test the state header uses - varbit first, widget as the
    // secondary, so it agrees with ge_offer_screen rather than being a
    // second opinion that can disagree with it.
    private boolean geOfferScreenNow()
    {
        try { return client.getVarbitValue(VarbitID.GE_SELECTEDSLOT) > 0 || isVisible(465, 26); }
        catch (Throwable t) { return false; }
    }

    private void rebuildGeOfferDump(boolean offerScreenOpen, long suggestedPrice)
    {
        if (!offerScreenOpen)
        {
            geOfferDump = "geoffer_state=offer_screen_closed\n";
            return;
        }

        StringBuilder r = new StringBuilder(2048);
        try
        {
            r.append("geoffer_state=ok\n");
            r.append("geoffer_price_read=").append(readOfferPrice()).append("\n");
            r.append("geoffer_price_source=").append(offerPriceSource).append("\n");
            r.append("geoffer_quantity_varbit=")
                    .append(client.getVarbitValue(VarbitID.GE_NEWOFFER_QUANTITY)).append("\n");
            r.append("geoffer_scan_target=").append(suggestedPrice).append("\n");

            // Which varps currently hold the suggested price. With a price
            // typed in by hand, one of these is the one we want.
            if (suggestedPrice > 0)
            {
                StringBuilder hitsInt = new StringBuilder();
                try
                {
                    int[] varps = client.getVarps();
                    if (varps != null)
                        for (int i = 0; i < varps.length; i++)
                            if (varps[i] == suggestedPrice)
                                hitsInt.append(hitsInt.length() == 0 ? "" : ",").append(i);
                }
                catch (Throwable t) { hitsInt.append("read_error"); }
                r.append("geoffer_scan_varps=").append(hitsInt).append("\n");

                StringBuilder hitsLong = new StringBuilder();
                try
                {
                    long[] lv = client.getVarpsLong();
                    if (lv != null)
                        for (int i = 0; i < lv.length; i++)
                            if (lv[i] == suggestedPrice)
                                hitsLong.append(hitsLong.length() == 0 ? "" : ",").append(i);
                }
                catch (Throwable t) { hitsLong.append("read_error"); }
                r.append("geoffer_scan_varps_long=").append(hitsLong).append("\n");
            }
            else
            {
                r.append("geoffer_scan_varps=no_suggestion\n");
                r.append("geoffer_scan_varps_long=no_suggestion\n");
            }

            // The offer container's own text, as a second route to the price
            // and the thing to fall back on if no varp turns out to carry it.
            Widget c = client.getWidget(InterfaceID.GE_OFFERS, 26);
            if (c == null)
            {
                r.append("geoffer_container=not_loaded\n");
            }
            else
            {
                Widget[] kids = c.getChildren();
                r.append("geoffer_container_children=")
                        .append(kids == null ? -1 : kids.length).append("\n");
                if (kids != null)
                    for (int i = 0; i < kids.length; i++)
                    {
                        Widget k = kids[i];
                        if (k == null) continue;
                        String txt = "";
                        try { txt = k.getText(); } catch (Throwable ignored) { }
                        if (txt == null || txt.isEmpty()) continue;   // text children only
                        r.append("geoffer_child_").append(i)
                                .append(txt.contains("\n") ? "=<multiline>" : ("=" + txt))
                                .append(k.isHidden() ? "   [hidden]" : "")
                                .append("\n");
                    }
            }
        }
        catch (Throwable t)
        {
            r.append("geoffer_state=error\ngeoffer_error=")
                    .append(t.getClass().getSimpleName()).append(": ").append(t.getMessage())
                    .append("\n");
        }
        geOfferDump = r.toString();
    }

    private void handleGeOfferRequest(HttpExchange ex)
    {
        try { sendPlain(ex, "plugin_output_version=" + PLUGIN_OUTPUT_VERSION + "\n" + geOfferDump); }
        catch (Throwable t) { log.warn("GEVisualAid /geoffer error: {}", t.getMessage()); }
    }

    private void handleLoadoutRequest(HttpExchange ex)
    {
        try
        {
            sendPlain(ex, "plugin_output_version=" + PLUGIN_OUTPUT_VERSION + "\n" + loadoutBlock);
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid /loadout error: {}", t.getMessage());
        }
    }

    private void sendPlain(HttpExchange ex, String body) throws java.io.IOException
    {
        byte[] out = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-cache, no-store, must-revalidate");
        ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        ex.sendResponseHeaders(200, out.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(out); }
    }
    // -----------------------------------------------------------------------
    // 2.123 - THE HUMAN VIEW OF THE TIMERS. Same reasoning as /motherlode,
    // /widgets and /tick: the numbers are already in /state as ~80 lines
    // inside tens of kilobytes, which is not something anyone can watch a
    // potion run down in.
    //
    // THE AGE IS COMPUTED HERE, NOT BAKED IN. timersBlock is built once a
    // tick and handed to every reader, so an age inside it would freeze and
    // read as fresh for ever - the trap scene_age_ms and game_tick_age_ms
    // both named. Only the absolute stamp is stored.
    private void handleTimersRequest(HttpExchange ex)
    {
        StringBuilder sb = new StringBuilder(2048);
        try
        {
            String  body  = timersBlock;
            long    stamp = timersStampMs;
            long    age   = (stamp == 0) ? -1 : (System.currentTimeMillis() - stamp);

            sb.append("GE Visual Aid ").append(PLUGIN_OUTPUT_VERSION)
              .append("  -  timers and buffs\n");
            sb.append("read ").append(age < 0 ? "never" : (age + "ms ago")).append("\n\n");

            if (stamp == 0)
            {
                sb.append("NO READING YET. The block is built on the client\n");
                sb.append("thread in onGameTick, so this fills in once the\n");
                sb.append("client has ticked at least once.\n");
            }
            else if (body.startsWith("timers_state=offline"))
            {
                sb.append("LOGGED OUT. GameTick stops firing at the login\n");
                sb.append("screen, so there is nothing to read - this is not\n");
                sb.append("a fault.\n");
            }
            else
            {
                sb.append("ticks_per_step is MEASURED by watching one step go\n");
                sb.append("by. Until it is, eta_ticks is withheld as -1 rather\n");
                sb.append("than guessed - a varbit called _TIMER does not say\n");
                sb.append("what one of its units is worth.\n\n");
                sb.append("witnessed=false means this session has never seen\n");
                sb.append("the number move. A varbit reading 0 all day and the\n");
                sb.append("wrong varbit look identical until it moves once.\n\n");
                sb.append(body);
                sb.append("\nTHE CANNON BALL COUNT IS NOT RESOLVED. Two names in\n");
                sb.append("runelite-api disagree about varp 3 (VarPlayer.CANNON_AMMO\n");
                sb.append("vs gameval ROCKTHROWER), so all five candidates are above.\n");
                sb.append("Set a cannon up with a KNOWN number of balls, read this\n");
                sb.append("once, and whichever varp equals the count is the ammo.\n");
            }
            sendPlain(ex, sb.toString());
        }
        catch (Throwable t)
        {
            // Mirrors /tick: nothing in a page handler may escape, and the
            // exchange is closed either way.
            log.warn("GEVisualAid /timers error: {}", t.getMessage());
        }
        finally
        {
            ex.close();
        }
    }

    // 2.129 — THE HUMAN VIEW OF WHAT IS AROUND THE PLAYER. Josh: "cant it
    // show the npcs near me and what their actions are? we can see when im in
    // combat, cant we see what im in combat with and what they are attacking
    // me with". Same reasoning as /widgets, /tick, /motherlode and /geoffer:
    // the numbers were already in /state and unusable at the rate and size
    // their reader needed.
    //
    // EVERY WAY OF HAVING NOTHING TO SHOW NAMES WHICH WAY IT IS, because
    // "switched off", "logged out", "nothing within 10 tiles" and "no reading
    // yet" are four different repairs and an identical empty list.
    private void handleAttackRequest(HttpExchange ex)
    {
        try
        {
            boolean online;
            try { online = client.getGameState() == GameState.LOGGED_IN; }
            catch (Throwable t) { online = false; }

            StringBuilder r = new StringBuilder(1024);
            r.append("plugin_output_version=").append(PLUGIN_OUTPUT_VERSION).append("\n");

            // 2.134 - ?reset=yes throws the catalogue away. Spelled out rather
            // than a bare ?reset, because this is the one action on this page
            // that destroys data and a stray link must not fire it.
            String q = ex.getRequestURI().getRawQuery();
            if (q != null && q.contains("reset=yes"))
            {
                String what = NpcAttackLog.reset();
                attLogFlush(true);
                r.append("att_log_reset=").append(what).append("\n");
            }

            boolean on;
            try { on = config.attackStyleEnabled(); } catch (Throwable t) { on = false; }

            if (!on)
                r.append("attack_page_state=off"
                       + " - tick the \"Incoming attack style\" box in the"
                       + " plugin's settings\n");
            else if (!online)
                r.append("attack_page_state=offline - nothing to read at the"
                       + " login screen\n");
            else
                r.append("attack_page_state=ok\n");

            // The age is computed HERE, never baked into the cached string -
            // the scene_age_ms / game_tick_age_ms trap. A cached age reads as
            // fresh for ever.
            int nowTick = -1;
            try { nowTick = client.getTickCount(); } catch (Throwable ignored) { }
            r.append("att_nearby_tick=").append(attNearbyTick).append("\n");
            r.append("att_nearby_age_ticks=")
             .append(attNearbyTick < 0 || nowTick < 0 ? -1 : nowTick - attNearbyTick)
             .append("\n");

            if (on && online)
            {
                r.append(attSummaryBlock);
                r.append(attNearbyBlock);
                r.append(attSeenBlock);
                r.append(attLogBlock);
            }

            r.append("# attackable=true means the NPC offers \"Attack\" on"
                   + " right-click. That is what 2.129 requires before it"
                   + " calls anything MELEE - facing_me alone is also true of"
                   + " an NPC you are talking to.\n");
            r.append("# anim is published and never acted on: knowing which"
                   + " animation is an attack needs a per-monster table.\n");
            r.append("# a RANGED or MAGIC attack from an NPC whose projectile"
                   + " id is not in the table reads UNKNOWN and prays NOTHING."
                   + " Its id shows as att_projectile_id - send it over and it"
                   + " can be added.\n");
            r.append("# THE GAME NEVER LABELS AN ATTACK STYLE. Checked against"
                   + " runelite-api 1.13.4: Actor has no such field, so every"
                   + " style reading here is an inference.\n");
            r.append("# att_log_N is the CUMULATIVE catalogue, kept in"
                   + " npc_attacks.txt and read back at startup, busiest"
                   + " first. One row per NPC id + animation, for every NPC"
                   + " and not just bosses. verdict=never_projectiled on a"
                   + " well-sampled row is the one to look at: that attack"
                   + " throws nothing, so it is melee OR a ranged-styled"
                   + " attack, and only watching the fight separates them."
                   + " verdict=always_projectile:<id>:<style> is a chain with"
                   + " no guess in it. Nothing is concluded below "
                   + NpcAttackLog.MIN_SAMPLES + " samples.\n");
            r.append("# share= is that animation's share of everything the NPC"
                   + " has been seen to do, which is what separates a RARE"
                   + " SPECIAL from a main attack - seen=2 beside seen=15"
                   + " reads as undersampled when it may be fully sampled and"
                   + " simply rare. gap= is the tick spacing it appears on: an"
                   + " attack lands on the monster's own cadence, a BLOCK"
                   + " animation fires when your weapon does and is ragged."
                   + " Both are raw and nothing concludes from either.\n");
            r.append("# NOTHING IS EVER AUTO-PRAYED FROM THIS FILE. Auto-pray"
                   + " acts only on a live projectile, a held projectile style,"
                   + " a single-style NPC from npc_data, or an attackable NPC"
                   + " adjacent with nothing in flight. An animation it has"
                   + " never been told the meaning of cannot reach it.\n");
            r.append("# att_seen_N is one row per attack animation played at"
                   + " you, newest first. A row with proj= is ranged or magic"
                   + " and its projectile id names which. A row with NO proj"
                   + " is an attack with nothing in flight - real melee, or a"
                   + " ranged-styled attack that only its animation id can"
                   + " tell apart. Nothing here maps an animation to a style:"
                   + " send a boss's rows over and the pairing becomes a"
                   + " measurement.\n");

            byte[] out = r.toString().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
            ex.getResponseHeaders().set("Cache-Control", "no-cache, no-store, must-revalidate");
            ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
            ex.sendResponseHeaders(200, out.length);
            try (OutputStream os = ex.getResponseBody())
            {
                os.write(out);
            }
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid /attack error: {}", t.getMessage());
        }
        finally
        {
            ex.close();
        }
    }

    private void handleTickRequest(HttpExchange ex)
    {
        try
        {
            TickStamp s   = lastTick;
            long      now = System.currentTimeMillis();
            boolean   online;
            try { online = client.getGameState() == GameState.LOGGED_IN; }
            catch (Throwable t) { online = false; }

            long age = (s == null || s.ms == 0) ? -1 : (now - s.ms);
            String state;
            if (s == null || s.ms == 0)   state = "no_tick_yet";
            else if (!online)             state = "offline";
            else if (age > TICK_STALE_MS) state = "stale";
            else                          state = "live";

            long[] hist;
            synchronized (tickLock)
            {
                hist = new long[tickIntervalCount];
                // Oldest first, so the list reads left to right in time. With
                // fewer than TICK_HIST samples the ring has not wrapped and
                // position 0 is already the oldest.
                int start = (tickIntervalCount < TICK_HIST) ? 0 : tickIntervalPos;
                for (int i = 0; i < tickIntervalCount; i++)
                    hist[i] = tickIntervals[(start + i) % TICK_HIST];
            }

            long min = -1, max = -1, sum = 0;
            StringBuilder list = new StringBuilder();
            for (int i = 0; i < hist.length; i++)
            {
                if (i > 0) list.append(",");
                list.append(hist[i]);
                if (min < 0 || hist[i] < min) min = hist[i];
                if (max < 0 || hist[i] > max) max = hist[i];
                sum += hist[i];
            }
            String mean = hist.length == 0 ? "-1"
                    : String.format(java.util.Locale.ROOT, "%.1f", (double) sum / hist.length);

            StringBuilder r = new StringBuilder(512);
            r.append("plugin_output_version=").append(PLUGIN_OUTPUT_VERSION).append("\n");
            r.append("tick_state=").append(state).append("\n");
            r.append("tick_online=").append(online).append("\n");
            r.append("game_tick=").append(s == null ? -1 : s.tick).append("\n");
            r.append("game_tick_ms=").append(s == null ? 0 : s.ms).append("\n");
            r.append("tick_age_ms=").append(age).append("\n");
            r.append("tick_interval_ms=").append(s == null ? -1 : s.intervalMs).append("\n");
            r.append("tick_stale_after_ms=").append(TICK_STALE_MS).append("\n");
            r.append("tick_intervals_n=").append(hist.length).append("\n");
            r.append("tick_interval_min_ms=").append(min).append("\n");
            r.append("tick_interval_max_ms=").append(max).append("\n");
            r.append("tick_interval_mean_ms=").append(mean).append("\n");
            r.append("tick_intervals=").append(list).append("\n");

            byte[] out = r.toString().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
            ex.getResponseHeaders().set("Cache-Control", "no-cache, no-store, must-revalidate");
            ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
            ex.sendResponseHeaders(200, out.length);
            try (OutputStream os = ex.getResponseBody())
            {
                os.write(out);
            }
        }
        catch (Throwable t)
        {
            log.warn("GEVisualAid /tick error: {}", t.getMessage());
        }
        finally
        {
            ex.close();
        }
    }

    // -----------------------------------------------------------------------
    // Widget helpers
    // -----------------------------------------------------------------------
    private Widget getOfferChild(int child)
    {
        Widget c = client.getWidget(465, 26);
        return c == null ? null : c.getChild(child);
    }

    private Rectangle fullBounds(Widget w)
    {
        return new Rectangle(0, 0, w.getWidth(), w.getHeight());
    }

    private Widget findInventoryItem(Widget inv, int unnotedId)
    {
        Widget noted = null, unnoted = null;
        for (Widget w : inv.getDynamicChildren())
        {
            int id = w.getItemId();
            if (id < 0) continue;
            ItemComposition c = client.getItemDefinition(id);
            if (c.getNote() != -1 && c.getLinkedNoteId() == unnotedId) noted = w;
            else if (id == unnotedId) unnoted = w;
        }
        return noted != null ? noted : unnoted;
    }

    private int inventoryCount(Widget inv, int itemId)
    {
        int total = 0;
        for (Widget w : inv.getDynamicChildren())
            if (w.getItemId() == itemId) total += w.getItemQuantity();
        return total;
    }

    // -----------------------------------------------------------------------
    // Suggestion type checks
    // -----------------------------------------------------------------------
    private boolean isBuy(Object s)    throws Exception { return (boolean) invoke(s, "isBuySuggestion"); }
    private boolean isSell(Object s)   throws Exception { return (boolean) invoke(s, "isSellSuggestion"); }
    private boolean isAbort(Object s)  throws Exception { return (boolean) invoke(s, "isAbortSuggestion"); }
    private boolean isModify(Object s) throws Exception { return (boolean) invoke(s, "isModifySuggestion"); }
    private boolean isWait(Object s)   throws Exception { return (boolean) invoke(s, "isWaitSuggestion"); }
    private int     getOpenSlot()      { return client.getVarbitValue(VarbitID.GE_SELECTEDSLOT) - 1; }

    private String getStringSafe(Object o, String m)
    {
        try { return (String) invoke(o, m); } catch (Exception e) { return ""; }
    }

    // 2.100: THE SUGGESTION PRICE IS 64-BIT AND MUST STAY THAT WAY.
    // `Suggestion.price` is a `long` in Copilot's own model. getIntSafe()
    // unboxes via Number and calls intValue(), which SILENTLY TRUNCATES above
    // ~2.1b - and the truncated value would be compared against the real
    // offer price, so set_price would fire for ever on an expensive item
    // without ever matching. Same rule as 2.97: widen, do not cast.
    private long getLongSafe(Object o, String m)
    {
        try
        {
            Object v = invoke(o, m);
            return (v instanceof Number) ? ((Number) v).longValue() : -1L;
        }
        catch (Exception e) { return -1L; }
    }

    private int getIntSafe(Object o, String m)
    {
        // V2.20: was `(int) invoke(o, m)`. A hard cast on a boxed Long throws
        // ClassCastException, which the catch swallowed as -1 — that is why
        // target_price read -1 after Copilot widened price to 64-bit while
        // itemId/quantity stayed 32-bit. Unbox via Number instead so any
        // numeric width works.
        try
        {
            Object v = invoke(o, m);
            return (v instanceof Number) ? ((Number) v).intValue() : -1;
        }
        catch (Exception e) { return -1; }
    }

    private boolean getBoolSafe(Object o, String m)
    {
        try { return (boolean) invoke(o, m); } catch (Exception e) { return false; }
    }

    // -----------------------------------------------------------------------
    // Reflection — Copilot link (optional)
    // -----------------------------------------------------------------------
    private void linkToCopilot()
    {
        for (Plugin p : pluginManager.getPlugins())
        {
            if (!p.getClass().getName().equals(
                    "com.flippingcopilot.controller.FlippingCopilotPlugin")) continue;

            log.info("GEVisualAid: found FlippingCopilotPlugin, linking...");
            // 2.92: keep the Plugin itself. Everything below is reflected OUT
            // of it and any of it can be rebuilt underneath us; without the
            // instance there is nothing to re-read from.
            copilotPlugin                = p;
            suggestionManager            = getField(p, "suggestionManager");
            accountStatusManager         = getField(p, "accountStatusManager");
            // V2.18: was two hardcoded field-name lookups; both returned null
            // after a Copilot refactor, silently blanking every copilot_* pref.
            suggestionPreferencesManager = findPreferencesManager(p);

            // 2.144: was a single hardcoded hop through `tooltipController`.
            // Copilot DELETED that class on 2026-12-06 (measured: it is in the
            // 05/12 jar and gone from the 06/12 one, replaced by
            // ui/GeOfferTooltipOverlay), so the hop returned null, every
            // portfolio and holds field published blank, and all three VMs
            // reported it as "no_copilot" — which was false, because Copilot was
            // right there and its preferences were linking fine.
            profitCalculator = findProfitCalculator(p);

            if (suggestionManager != null)
                log.info("GEVisualAid: linked to Copilot suggestionManager successfully");
            else
                log.warn("GEVisualAid: could not read Copilot fields");
            return;
        }
        log.warn("GEVisualAid: FlippingCopilotPlugin not loaded \u2014 GE monitor mode only");
    }

    private void linkToApm()
    {
        for (Plugin p : pluginManager.getPlugins())
        {
            if (!p.getClass().getName().equals("com.apm.ApmPlugin")) continue;
            apmPlugin = p;
            log.info("GEVisualAid: linked to ApmPlugin successfully");
            return;
        }
        log.info("GEVisualAid: ApmPlugin not loaded — APM will read as 0");
    }

    /** Returns int[]{currentApm, sessionAvgApm} from ApmPlugin via reflection, or {0,0}. */
    private int[] getApmValues()
    {
        if (apmPlugin == null) return new int[]{0, 0};
        try
        {
            int currentApm = (int) getFieldValue(apmPlugin, "currentApm");
            int total      = (int) getFieldValue(apmPlugin, "totalInputCount");
            int seconds    = (int) getFieldValue(apmPlugin, "seconds");
            int sessionAvg = seconds > 0 ? (int)(total / (seconds / 60.0)) : 0;
            return new int[]{currentApm, sessionAvg};
        }
        catch (Exception e)
        {
            log.warn("GEVisualAid: APM read error: {}", e.getMessage());
            return new int[]{0, 0};
        }
    }

    private Object getFieldValue(Object obj, String name) throws Exception
    {
        Class<?> cls = obj.getClass();
        while (cls != null)
        {
            try
            {
                Field f = cls.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(obj);
            }
            catch (NoSuchFieldException ignored) { cls = cls.getSuperclass(); }
        }
        throw new NoSuchFieldException(name + " not found in hierarchy of "
                + obj.getClass().getSimpleName());
    }

    // V2.18: Locate Copilot's preferences manager without depending on a single
    // hardcoded field name. Pass 1 tries the known names (quietly — a miss here
    // is expected after a rename and should not log a warning). Pass 2 scans
    // every field in the class hierarchy for one whose TYPE name contains
    // "Preferences". Logs whichever route succeeded so a future rename is
    // visible in client.log rather than silently blanking the copilot_* fields.
    // 2.142: A NAME THAT CONTAINS "PREFERENCES" IS NOT A PREFERENCES MANAGER.
    //
    // The Flipping Copilot build of 2026-12-01 began migrating to a reactive
    // state architecture and added to FlippingCopilotPlugin:
    //
    //   private com.flippingcopilot.rs.AccountSuggestionPreferencesRS accountPreferences;
    //
    // whose TYPE NAME contains "Preferences", so pass 2's type scan bound it
    // and returned — before the one-hop pass that would have found the real
    // manager, which is still exactly where 2.140 left it
    // (AccountStatusManager.suggestionPreferencesManager, verified by javap
    // against the installed jar). The RS object is a ReactiveStateImpl holder
    // and has no sellOnlyMode, so the FIRST read in buildCopilotPreferencesState
    // threw NoSuchFieldException and blanked all ten copilot_* fields on every
    // VM. Observed live on Branch and Credit at 22:47 on 2026-12-01:
    // copilot_prefs_link=read_error:NoSuchFieldException while both were logged
    // in and Copilot was plainly working.
    //
    // THE SEARCH WAS MATCHING ON A NAME AND NOT CHECKING WHAT IT FOUND. Every
    // pass now has to prove the candidate actually answers getTimeframe()
    // before accepting it, so a decoy is skipped and the search carries on
    // instead of stopping on the first thing that reads like the right object.
    // This is the no-lookup-table rule in another costume: a type name is a
    // label, and a label rots. The capability does not.
    //
    // Static and package-visible on purpose, the same as portfolioGeShare and
    // filterNameMatches, so a checker calls the REAL compiled rule.
    static boolean isPreferencesManager(Object v)
    {
        if (v == null) return false;
        try { v.getClass().getMethod("getTimeframe"); return true; }
        catch (NoSuchMethodException e) { return false; }
        catch (Exception e) { return false; }
    }

    // 2.144: FIND THE PROFIT CALCULATOR BY TYPE, NOT BY THE NAME OF WHAT HOLDS
    // IT. This is V2.18's findPreferencesManager applied to the second
    // reflected object that has now moved under us.
    //
    // WHAT HAPPENED. Josh, 2026-12-06: "I don't think the holds are correctly
    // tracking anymore in tracker ... no breakdown — plugin says no_copilot" on
    // all three VMs. Copilot shipped a build that morning (two jars side by side
    // in .runelite/plugins, 05/12 07:40 and 06/12 08:36) which DELETED
    // controller/TooltipController — the single object we hopped through to
    // reach the ProfitCalculator. One `getField(p, "tooltipController")`
    // returning null blanked every holds figure, the portfolio breakdown and the
    // GE/hold split.
    //
    // THE CLASS WE ACTUALLY WANT NEVER CHANGED. util/ProfitCalculator is in both
    // jars and `portfolioStateRS`, `buildSummaryData` and
    // `buildGeQuantitiesByItemId` are identical between them — so nothing about
    // the data moved. Only the route did. A route pinned to one field name is a
    // lookup table with one row, and this file forbids those because they
    // MISLABEL RATHER THAN FAIL LOUDLY: the holds panel read "+0 GP, none of it
    // listed yet" all morning, which is a sentence about a portfolio, not about
    // a broken link.
    //
    // So: try the holders we know by name first, because that is one get() and
    // deterministic — and `slotProfitColorizer` is present in BOTH builds, so
    // this resolves on the old jar and the new one with no rollout ordering.
    // Then, if every name fails, SCAN every field of the plugin for anything
    // holding a field whose type is named ProfitCalculator. The next rename
    // costs nothing.
    //
    // Matching on the TYPE's simple name rather than an imported class is
    // deliberate: this plugin does not compile against Copilot at all, so there
    // is no type here to compare with.
    private Object findProfitCalculator(Object plugin)
    {
        copilotProfitHolderField = null;
        copilotProfitField       = null;

        // Fast, deterministic path: holders we have actually seen hold one.
        // tooltipController last, because it is the one that just died.
        for (String holderName : new String[]{ "slotProfitColorizer", "geOfferTooltipOverlay",
                                               "suggestionPanel", "tooltipController" })
        {
            try
            {
                Field hf = findDeclaredField(plugin.getClass(), holderName);
                if (hf == null) continue;
                hf.setAccessible(true);
                Object holder = hf.get(plugin);
                if (holder == null) continue;
                Field pf = findFieldOfType(holder.getClass(), "ProfitCalculator");
                if (pf == null) continue;
                pf.setAccessible(true);
                Object v = pf.get(holder);
                if (v == null) continue;
                copilotProfitHolderField = hf;
                copilotProfitField       = pf;
                copilotProfitRoute       = "field:" + holderName;
                copilotProfitWarned      = false;
                log.info("GEVisualAid: ProfitCalculator linked via '{}' (type {})",
                        holderName, v.getClass().getSimpleName());
                return v;
            }
            catch (Exception ignored) { }
        }

        // Durable path: every field on the plugin, looking for the TYPE.
        Class<?> cls = plugin.getClass();
        while (cls != null)
        {
            for (Field hf : cls.getDeclaredFields())
            {
                try
                {
                    hf.setAccessible(true);
                    Object holder = hf.get(plugin);
                    if (holder == null) continue;
                    // The plugin might hold one directly as well as via a holder.
                    if (holder.getClass().getSimpleName().equals("ProfitCalculator"))
                    {
                        copilotProfitHolderField = hf;
                        copilotProfitField       = null;      // the field IS it
                        copilotProfitRoute       = "direct:" + hf.getName();
                        copilotProfitWarned      = false;
                        log.info("GEVisualAid: ProfitCalculator found directly on field '{}'", hf.getName());
                        return holder;
                    }
                    Field pf = findFieldOfType(holder.getClass(), "ProfitCalculator");
                    if (pf == null) continue;
                    pf.setAccessible(true);
                    Object v = pf.get(holder);
                    if (v == null) continue;
                    copilotProfitHolderField = hf;
                    copilotProfitField       = pf;
                    copilotProfitRoute       = "typescan:" + hf.getName();
                    copilotProfitWarned      = false;
                    log.info("GEVisualAid: ProfitCalculator linked by TYPE SCAN via '{}'", hf.getName());
                    return v;
                }
                catch (Exception ignored) { }
            }
            cls = cls.getSuperclass();
        }

        copilotProfitRoute = "no_holder_found";
        if (!copilotProfitWarned)
        {
            copilotProfitWarned = true;
            log.warn("GEVisualAid: no field on FlippingCopilotPlugin holds a ProfitCalculator — "
                    + "holds and portfolio will publish blank with copilot_profitcalc_route=no_holder_found");
        }
        return null;
    }

    /** First field on cls (or a superclass) whose type's simple name matches. */
    private Field findFieldOfType(Class<?> cls, String typeSimpleName)
    {
        while (cls != null)
        {
            for (Field f : cls.getDeclaredFields())
                if (f.getType().getSimpleName().equals(typeSimpleName)) return f;
            cls = cls.getSuperclass();
        }
        return null;
    }

    /** Declared field by name, walking superclasses; null rather than throwing. */
    private Field findDeclaredField(Class<?> cls, String name)
    {
        while (cls != null)
        {
            try { return cls.getDeclaredField(name); }
            catch (NoSuchFieldException ignored) { cls = cls.getSuperclass(); }
        }
        return null;
    }

    // 2.144: and RE-READ IT EVERY TICK, which is the half that made this a
    // whole-morning outage rather than a restart. linkToCopilot() runs only
    // behind `if (suggestionManager == null)`, and suggestionManager is built at
    // Copilot's startUp, so that gate shut for the session before Copilot's own
    // update had even been loaded. 2.92 fixed exactly this for the preferences
    // manager and left the ProfitCalculator on the old footing — the same trap
    // in the same function, for the third time (2.75 Rooftop, 2.92 prefs, this).
    //
    // Cheap path is two get()s. The expensive scan runs only while we have
    // nothing, and then only every COPILOT_PROFIT_RETRY_TICKS. A throw leaves
    // the existing link exactly as it was: a failed refresh must never be worse
    // than not refreshing.
    private static final int COPILOT_PROFIT_RETRY_TICKS = 50;   // ~30s at 600ms

    private void refreshCopilotProfitCalculator()
    {
        if (copilotPlugin == null) return;

        if (copilotProfitHolderField != null)
        {
            try
            {
                Object holder = copilotProfitHolderField.get(copilotPlugin);
                if (holder != null)
                {
                    Object v = (copilotProfitField == null)
                             ? holder
                             : copilotProfitField.get(holder);
                    if (v != null) { profitCalculator = v; return; }
                }
            }
            catch (Exception ignored) { }
        }

        if (profitCalculator != null && copilotProfitHolderField != null) return;

        if (++copilotProfitRetryTicks < COPILOT_PROFIT_RETRY_TICKS) return;
        copilotProfitRetryTicks = 0;
        try
        {
            Object v = findProfitCalculator(copilotPlugin);
            if (v != null) profitCalculator = v;
        }
        catch (Exception ignored) { }
    }

    private Object findPreferencesManager(Object plugin)
    {
        Class<?> cls = plugin.getClass();
        while (cls != null)
        {
            for (String name : new String[]{ "preferencesManager", "suggestionPreferencesManager" })
            {
                try
                {
                    Field f = cls.getDeclaredField(name);
                    f.setAccessible(true);
                    Object v = f.get(plugin);
                    // 2.142: must ANSWER like a manager, not just be named one.
                    if (isPreferencesManager(v))
                    {
                        // 2.92: remember the Field, not just the value. Re-reading
                        // THIS field every tick is exact and costs one get(); the
                        // scan below is what we must not repeat every tick.
                        copilotPrefsField  = f;
                        copilotPrefsRoute  = "field:" + name;
                        copilotPrefsWarned = false;
                        log.info("GEVisualAid: preferences manager linked via field '{}' (type {})",
                                name, v.getClass().getSimpleName());
                        return v;
                    }
                }
                catch (Exception ignored) { }
            }
            cls = cls.getSuperclass();
        }

        cls = plugin.getClass();
        while (cls != null)
        {
            for (Field f : cls.getDeclaredFields())
            {
                if (!f.getType().getSimpleName().toLowerCase().contains("preferences")) continue;
                try
                {
                    f.setAccessible(true);
                    Object v = f.get(plugin);
                    // 2.142: the decoy this pass used to bind lives here —
                    // AccountSuggestionPreferencesRS matches on name alone.
                    if (isPreferencesManager(v))
                    {
                        copilotPrefsField  = f;
                        copilotPrefsRoute  = "typescan:" + f.getName();
                        copilotPrefsWarned = false;
                        log.info("GEVisualAid: preferences manager found by TYPE scan: field='{}' type='{}'",
                                f.getName(), f.getType().getSimpleName());
                        return v;
                    }
                }
                catch (Exception ignored) { }
            }
            cls = cls.getSuperclass();
        }

        // 2.140: ONE HOP DOWN, because in this build it is not on the plugin at
        // all. javap against the installed jar on 2026-11-05:
        //
        //   FlippingCopilotPlugin    - no field of a Preferences type
        //   AccountStatusManager     - private final SuggestionPreferencesManager
        //                              suggestionPreferencesManager
        //
        // So search the managers the plugin DOES hold for a Preferences-typed
        // field of their own. ONE hop only, and only through Copilot's own
        // classes: an unbounded object walk over a live plugin graph is how a
        // reflective reader starts touching RuneLite internals and client state
        // it has no business in, and it would also find the same manager by six
        // different paths depending on iteration order.
        cls = plugin.getClass();
        while (cls != null)
        {
            for (Field outer : cls.getDeclaredFields())
            {
                // Only Copilot's own types, and skip the obvious non-managers.
                Class<?> ot = outer.getType();
                if (ot.isPrimitive() || ot.isArray()) continue;
                String otName = ot.getName();
                if (!otName.startsWith("com.flippingcopilot.")) continue;
                try
                {
                    outer.setAccessible(true);
                    Object holder = outer.get(plugin);
                    if (holder == null) continue;
                    Class<?> hc = holder.getClass();
                    while (hc != null)
                    {
                        for (Field inner : hc.getDeclaredFields())
                        {
                            if (!inner.getType().getSimpleName().toLowerCase().contains("preferences")) continue;
                            inner.setAccessible(true);
                            Object v = inner.get(holder);
                            // 2.142: same proof required one hop down.
                            if (!isPreferencesManager(v)) continue;
                            copilotPrefsOuterField = outer;
                            copilotPrefsField      = inner;
                            copilotPrefsRoute      = "hop:" + outer.getName() + "." + inner.getName();
                            copilotPrefsWarned     = false;
                            log.info("GEVisualAid: preferences manager found ONE HOP down:"
                                    + " {}.{} (type {})", outer.getName(), inner.getName(),
                                    v.getClass().getSimpleName());
                            return v;
                        }
                        hc = hc.getSuperclass();
                    }
                }
                catch (Exception ignored) { }
            }
            cls = cls.getSuperclass();
        }

        // 2.92: this is now retried every ~30s rather than once per session, so
        // the warning is emitted once per dry spell instead of once per retry.
        // The important half is that copilot_prefs_link says so in the FEED \u2014
        // a warning in client.log is not something the AHK side can read.
        copilotPrefsRoute = "no_field_found";
        if (!copilotPrefsWarned)
        {
            copilotPrefsWarned = true;
            log.warn("GEVisualAid: NO preferences manager field found on FlippingCopilotPlugin "
                    + "\u2014 all copilot_* preference fields will be blank");
        }
        return null;
    }

    // -----------------------------------------------------------------------
    // 2.92: THE PREFERENCES MANAGER HAS TO BE RE-READ, NOT CACHED ONCE
    // -----------------------------------------------------------------------
    // Josh, 2026-09-09: "Flip timer unverifiable" fired on all three VMs about
    // ten minutes after launch and never again. `/tfguard` said "no reading
    // yet" on all three, permanently \u2014 the AHK guard had NEVER once managed to
    // read copilot_timeframe_minutes, because the plugin was publishing it
    // EMPTY all day.
    //
    // Cause: onGameTick re-runs linkToCopilot() only when suggestionManager is
    // null, and linkToCopilot() resolves all four handles together. Copilot
    // builds its suggestionManager at startUp but its preferences manager is
    // per-account and does not exist until login \u2014 so at RuneLite start we
    // captured suggestionManager (non-null, gate now closed for ever) and a
    // null preferences manager, and never looked again for the rest of the
    // session. This is exactly the 2.75 Rooftop coursesManager trap in a
    // second place: RE-READ REFLECTED SUB-OBJECTS, NEVER CACHE THEM.
    //
    // Cheap path first: re-read the SAME Field every tick, which is one get().
    // The expensive path \u2014 the full name-then-type scan \u2014 runs only while we
    // have nothing, and then only every COPILOT_PREFS_RETRY_TICKS.
    //
    // A failed refresh is never allowed to be worse than not refreshing: any
    // throw leaves the existing link exactly as it was.
    private static final int COPILOT_PREFS_RETRY_TICKS = 50;   // ~30s at 600ms

    private void refreshCopilotPreferences()
    {
        if (copilotPlugin == null) return;

        if (copilotPrefsField != null)
        {
            try
            {
                // 2.140: BOTH links re-read, every tick. The holder is itself a
                // sub-object of the plugin, so it is exactly the thing 2.75 was
                // written about: a restarted plugin keeps its Plugin object and
                // rebuilds what is inside, and caching the holder would leave us
                // reading a manager nobody uses any more while everything looked
                // linked. A null holder is the same case as a null field below -
                // Copilot has torn it down - so keep both Fields and say so.
                Object owner = copilotPlugin;
                if (copilotPrefsOuterField != null)
                {
                    owner = copilotPrefsOuterField.get(copilotPlugin);
                    if (owner == null)
                    {
                        if (suggestionPreferencesManager != null)
                            log.info("GEVisualAid: Copilot preferences HOLDER went null on field '{}'",
                                    copilotPrefsOuterField.getName());
                        suggestionPreferencesManager = null;
                        copilotPrefsRoute = "holder_null:" + copilotPrefsOuterField.getName();
                        return;
                    }
                }
                Object live = copilotPrefsField.get(owner);
                if (live != null)
                {
                    if (live != suggestionPreferencesManager)
                    {
                        suggestionPreferencesManager = live;
                        log.info("GEVisualAid: Copilot preferences manager appeared/was replaced - relinked via '{}'",
                                copilotPrefsField.getName());
                    }
                    return;
                }
                // The field we know about has gone back to null \u2014 Copilot has
                // torn it down (logout, profile switch). Drop the value but KEEP
                // the field: it is still the right place to look next tick.
                if (suggestionPreferencesManager != null)
                    log.info("GEVisualAid: Copilot preferences manager went null on field '{}'",
                            copilotPrefsField.getName());
                suggestionPreferencesManager = null;
                copilotPrefsRoute = "field_null:" + copilotPrefsField.getName();
                return;
            }
            catch (Throwable ignored) { return; }
        }

        if (copilotPrefsRetryTicks > 0)
        {
            copilotPrefsRetryTicks--;
            return;
        }
        copilotPrefsRetryTicks = COPILOT_PREFS_RETRY_TICKS;
        suggestionPreferencesManager = findPreferencesManager(copilotPlugin);
    }

    private Object getField(Object obj, String name)
    {
        Class<?> cls = obj.getClass();
        while (cls != null)
        {
            try
            {
                Field f = cls.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(obj);
            }
            catch (NoSuchFieldException ignored) { cls = cls.getSuperclass(); }
            catch (Exception e)
            {
                log.warn("getField({}) failed: {}", name, e.getMessage());
                return null;
            }
        }
        log.warn("getField({}) not found in hierarchy", name);
        return null;
    }

    // -----------------------------------------------------------------------
    // Plugin v2.6 — Pull the full PortfolioSummaryData from Flipping Copilot
    // in a single reflection traversal, plus expose the portfolio's tracked
    // item-ID set for the untracked-inventory alert. Both reach via the
    // already-linked profitCalculator. The chain is:
    //   profitCalculator
    //     .portfolioStateRS                         (PortfolioStateRS field)
    //     .get()                                    (returns PortfolioState)
    //     .getSummaryData()  / .getItemCardDataByItemId()
    //
    // getPortfolioSummary() returns long[5] in the order:
    //   [0] portfolio_market_value     ← getPortfolioMarketValue()
    //   [1] portfolio_unrealised_profit ← getUnrealizedProfit()
    //   [2] portfolio_cash_value       ← getCashValue()
    //   [3] portfolio_assets_value     ← getAssetsValue()
    //   [4] portfolio_locked_buy_cash  ← getLockedBuyCash()
    // Returns null (not zeros) on failure so the emit site can distinguish
    // "Copilot disconnected" from "all values genuinely zero".
    //
    // getInPortfolioItemIds() (v2.7) iterates the map entries and returns
    // the IDs where isInPortfolio=true or portfolioQuantity>0. Returns
    // null on failure so the alert path can skip emitting rather than
    // false-flag every inventory item as untracked.
    // -----------------------------------------------------------------------
    private Object getPortfolioState()
    {
        if (profitCalculator == null) return null;
        try
        {
            Object portfolioStateRS = getField(profitCalculator, "portfolioStateRS");
            if (portfolioStateRS == null) return null;
            java.lang.reflect.Method getMethod = portfolioStateRS.getClass().getMethod("get");
            return getMethod.invoke(portfolioStateRS);
        }
        catch (Throwable t)
        {
            log.debug("getPortfolioState failed: {}", t.getMessage());
            return null;
        }
    }

    private long[] getPortfolioSummary()
    {
        Object portfolioState = getPortfolioState();
        if (portfolioState == null) return null;
        try
        {
            java.lang.reflect.Method getSummaryMethod = portfolioState.getClass().getMethod("getSummaryData");
            Object summary = getSummaryMethod.invoke(portfolioState);
            if (summary == null) return null;

            Class<?> sCls = summary.getClass();
            long marketValue   = ((Number) sCls.getMethod("getPortfolioMarketValue").invoke(summary)).longValue();
            long unrealised    = ((Number) sCls.getMethod("getUnrealizedProfit").invoke(summary)).longValue();
            long cashValue     = ((Number) sCls.getMethod("getCashValue").invoke(summary)).longValue();
            long assetsValue   = ((Number) sCls.getMethod("getAssetsValue").invoke(summary)).longValue();
            long lockedBuyCash = ((Number) sCls.getMethod("getLockedBuyCash").invoke(summary)).longValue();
            return new long[]{ marketValue, unrealised, cashValue, assetsValue, lockedBuyCash };
        }
        catch (Throwable t)
        {
            log.debug("getPortfolioSummary failed: {}", t.getMessage());
            return null;
        }
    }

    /**
     * v2.7 — Item IDs currently marked as "in the portfolio" by Flipping
     * Copilot. The map itemCardDataByItemId contains entries for every
     * item FC knows about (inventory items, recent flips, etc.) — NOT
     * just the actively-tracked ones. v2.8 expanded the tracking check
     * to cover four FC-side indicators (any one positive = tracked):
     *   isInPortfolio                 (boolean)
     *   isPartiallyInPortfolio        (boolean — catches the Earth-orb
     *                                  partial-stack case)
     *   portfolioQuantity > 0         (long)
     *   notInPortfolioQuantity <
     *     runeliteInventoryQuantity   (some portion is in portfolio)
     *
     * Returns null if the reflection chain breaks at any point so the
     * caller can skip the alert rather than false-flag every item.
     *
     * Side-effects diagnostic counts via the passed-in int[2]:
     *   [0] = total map entries (how many items FC knows about)
     *   [1] = entries that pass the tracking check above
     *
     * Side-effects per-item card data via the passed-in Map for any
     * item the caller might still flag — used by the diagnostic emitter
     * so we don't traverse the FC map twice per write.
     */
    private java.util.Set<Integer> getInPortfolioItemIds(
            int[] counts,
            java.util.Map<Integer, Object> cardDataByItemId)
    {
        Object portfolioState = getPortfolioState();
        if (portfolioState == null) return null;
        try
        {
            java.lang.reflect.Method getMapMethod =
                    portfolioState.getClass().getMethod("getItemCardDataByItemId");
            Object mapObj = getMapMethod.invoke(portfolioState);
            if (!(mapObj instanceof java.util.Map)) return null;

            @SuppressWarnings("unchecked")
            java.util.Map<Integer, ?> rawMap = (java.util.Map<Integer, ?>) mapObj;

            java.util.Set<Integer> tracked = new java.util.HashSet<>();
            int total = 0;
            int inPortfolio = 0;
            for (java.util.Map.Entry<Integer, ?> entry : rawMap.entrySet())
            {
                total++;
                Object cardData = entry.getValue();
                if (cardData == null) continue;

                // Stash for diagnostic emitter — we re-read specific
                // fields from the same object rather than refetching.
                if (cardDataByItemId != null)
                {
                    cardDataByItemId.put(entry.getKey(), cardData);
                }

                if (cardDataSaysTracked(cardData))
                {
                    tracked.add(entry.getKey());
                    inPortfolio++;
                }
            }

            if (counts != null && counts.length >= 2)
            {
                counts[0] = total;
                counts[1] = inPortfolio;
            }
            return tracked;
        }
        catch (Throwable t)
        {
            log.debug("getInPortfolioItemIds failed: {}", t.getMessage());
            return null;
        }
    }

    /**
     * v2.8/v2.12 — Returns true if FC considers this PortfolioItemCardData
     * to be currently in the portfolio. v2.8 had a four-way OR check;
     * v2.12 simplified to the canonical isInPortfolio() flag after
     * confirmation from the FC source that:
     *
     *   isInPortfolio()           ⟺ portfolioQuantity > 0
     *   isPartiallyInPortfolio()  ⟹ isInPortfolio()  (strict subset)
     *
     * So the v2.8 four-way OR collapses to a single check. The
     * additional checks added defensive overhead without semantic
     * value — and the suggestion-list union from v2.9 (which v2.12
     * also removed) was the actual source of false negatives, not
     * any missing card-data flag.
     *
     * This mirrors what FC's own InventorySlotTooltipDataProvider
     * does for the per-slot tooltip: "data != null && data.isInPortfolio()".
     */
    private boolean cardDataSaysTracked(Object cardData)
    {
        if (cardData == null) return false;
        Boolean flag = safeInvokeBool(cardData, cardData.getClass(), "isInPortfolio");
        return Boolean.TRUE.equals(flag);
    }

    /** Reflective method invoke returning Boolean or null on failure. */
    private Boolean safeInvokeBool(Object target, Class<?> cls, String methodName)
    {
        try
        {
            Object v = cls.getMethod(methodName).invoke(target);
            return v instanceof Boolean ? (Boolean) v : null;
        }
        catch (Throwable t) { return null; }
    }

    /**
     * 2.105 — like safeInvokeLong, but NULL when the method is not there.
     *
     * The difference matters exactly once, and it is the trap this suite
     * keeps walking into. 2.99 established that the plugin hub is keyed on
     * the CLIENT version, so a VM pinned to an older RuneLite is handed an
     * older Flipping Copilot jar - and an older PortfolioItemCardData may
     * have no getRuneliteGeQuantity at all. safeInvokeLong would return 0
     * there, which reads as "none of it is listed", which puts the entire
     * holding into the amber band and quietly inflates capital in use on
     * exactly the machine that is already behind. Nothing would error.
     */
    private Long safeInvokeLongOrNull(Object target, Class<?> cls, String methodName)
    {
        try
        {
            Object v = cls.getMethod(methodName).invoke(target);
            return v instanceof Number ? Long.valueOf(((Number) v).longValue()) : null;
        }
        catch (Throwable t) { return null; }
    }

    /** Reflective method invoke returning long, defaulting to 0 on failure. */
    private long safeInvokeLong(Object target, Class<?> cls, String methodName)
    {
        try
        {
            Object v = cls.getMethod(methodName).invoke(target);
            return v instanceof Number ? ((Number) v).longValue() : 0L;
        }
        catch (Throwable t) { return 0L; }
    }

    /**
     * v2.11 — Convert a raw inventory item ID to its unnoted form via
     * ItemController.toUnnotedItemId(). FC's portfolio stores the
     * unnoted ID even when the player holds the noted form, so any
     * portfolio-membership check has to convert first. Earth orb's
     * inventory ID is 576 (noted, stackable) but FC's portfolio stores
     * 575 (unnoted) — without this conversion every Earth orb check
     * misses.
     *
     * Path:
     *   accountStatusManager  (already linked in linkToCopilot)
     *     .itemController     (ItemController field)
     *     .toUnnotedItemId(int) → int
     *
     * Returns the original ID if the reflection chain breaks so we
     * degrade to v2.10 behaviour rather than blocking the alert
     * entirely.
     */
    private int toUnnotedItemId(int rawId)
    {
        if (accountStatusManager == null) return rawId;
        try
        {
            Object itemController = getField(accountStatusManager, "itemController");
            if (itemController == null) return rawId;
            java.lang.reflect.Method m =
                    itemController.getClass().getMethod("toUnnotedItemId", int.class);
            Object result = m.invoke(itemController, rawId);
            return result instanceof Number ? ((Number) result).intValue() : rawId;
        }
        catch (Throwable t)
        {
            log.debug("toUnnotedItemId({}) failed: {}", rawId, t.getMessage());
            return rawId;
        }
    }

    /**
     * v2.9 — Reads the server-authoritative portfolio item-ID set from
     * the Suggestion object. Path:
     *   suggestionManager.getSuggestion()  → Suggestion
     *     .portfolioItems                  → List<Suggestion.PortfolioItem>
     *       .itemId                        → int (one per entry)
     *
     * This is the source we need for items that exist in the user's
     * portfolio but have no PortfolioItemCardData entry — typically
     * stackable consumables like Earth orb that get added to portfolio
     * before FC has any other state for them.
     *
     * Returns an empty set (not null) when the reflection chain breaks,
     * because the union semantics work fine with an empty contribution
     * — we don't want to suppress the entire alert just because this
     * one source is unavailable.
     */
    private java.util.Set<Integer> getPortfolioItemIdsFromSuggestion()
    {
        java.util.Set<Integer> ids = new java.util.HashSet<>();
        if (suggestionManager == null) return ids;
        try
        {
            java.lang.reflect.Method getSugMethod =
                    suggestionManager.getClass().getMethod("getSuggestion");
            Object suggestion = getSugMethod.invoke(suggestionManager);
            if (suggestion == null) return ids;

            Object portfolioItems = getField(suggestion, "portfolioItems");
            if (!(portfolioItems instanceof java.util.List)) return ids;

            for (Object pi : (java.util.List<?>) portfolioItems)
            {
                if (pi == null) continue;
                try
                {
                    java.lang.reflect.Field idField = pi.getClass().getDeclaredField("itemId");
                    idField.setAccessible(true);
                    Object idObj = idField.get(pi);
                    if (idObj instanceof Number)
                    {
                        ids.add(((Number) idObj).intValue());
                    }
                }
                catch (Throwable ignored) { /* skip this entry, continue */ }
            }
        }
        catch (Throwable t)
        {
            log.debug("getPortfolioItemIdsFromSuggestion failed: {}", t.getMessage());
        }
        return ids;
    }

    /**
     * v2.6 — Build the portfolio_* emit block. Five lines pulled from one
     * PortfolioSummaryData traversal. All zero-defaulted on null so the
     * field set stays stable for AHK consumers.
     */
    private String buildPortfolioState()
    {
        long[] s = getPortfolioSummary();
        if (s == null)
        {
            return "portfolio_market_value=0\n"
                    + "portfolio_unrealised_profit=0\n"
                    + "portfolio_cash_value=0\n"
                    + "portfolio_assets_value=0\n"
                    + "portfolio_locked_buy_cash=0\n";
        }
        return "portfolio_market_value="     + s[0] + "\n"
                + "portfolio_unrealised_profit=" + s[1] + "\n"
                + "portfolio_cash_value="       + s[2] + "\n"
                + "portfolio_assets_value="     + s[3] + "\n"
                + "portfolio_locked_buy_cash="  + s[4] + "\n";
    }

    /**
     * 2.104 — THE PORTFOLIO TOTAL IS A SUM, SO PUBLISH ITS TERMS.
     *
     * Josh: "rather than just credit 14.1m gp, under it, have what items are
     * being held and how much current profit or loss etc?"
     *
     * `portfolio_unrealised_profit` has shipped since 2.5 as one number per
     * account, and one number cannot say whether +14.1m is four calm holds or
     * one big winner hiding three losers. Flipping Copilot already has the
     * breakdown: PortfolioStateRS.buildSummaryData() is
     *
     *     for (PortfolioItemCardData item : map.values())
     *         if (item.isInPortfolio())
     *             unrealizedProfit += item.portfolioUnrealizedProfit();
     *
     * so the rows below are the TERMS OF THE SUM Josh is already looking at,
     * read from the same map with the same filter. That is the whole reason
     * this is safe: it is not a second calculation of the same quantity, it
     * is the first one taken apart.
     *
     * AND IT CHECKS ITSELF. `portfolio_items_profit_sum` is added up here and
     * compared with `portfolio_unrealised_profit`; `portfolio_items_check`
     * reports `ok` or `mismatch:<delta>`. A breakdown that does not add up to
     * the headline is the mislabel-rather-than-fail-loudly trap in its purest
     * form - it would look authoritative and be wrong - so it says so instead.
     *
     * The per-item profit uses FC's OWN portfolioUnrealizedProfit() rather
     * than qty * unitProfit computed here. Their method treats a null unit
     * profit as zero, and reimplementing that is how the two drift apart.
     *
     * ONE PIPE-SEPARATED FIELD, not N numbered ones: this has to cross into
     * Flipping.ahk, and `untracked_inv_list` already set that precedent in
     * 2.6. Rows are sorted by absolute profit, biggest first, so the cap
     * below keeps the holds that matter rather than an arbitrary handful.
     */
    /**
     * 2.106 — "10M EXPECTED IN THE GE AND 10M IN HOLDS" IS 10M, NOT 20M.
     *
     * Josh: *"what id see sometimes is 10m expected profit in the ge, and 10m
     * in holds. So id think there’s 20m to be earned but it’s the same."*
     *
     * He is right, and the suite has been inviting that reading since V9.01,
     * where the tracker’s own comment claims the two are "distinct". They are
     * not. Read in Copilot’s `ProfitCalculator.getProfitByItemName`, which fed
     * every `slot_N_copilot_profit` until Copilot deleted it on 2026-12-06 —
     * the field now comes from `calculateSlotProfit(int)` (2.147), which ends
     * in the same multiply, so the reasoning below is unchanged:
     *
     *     if (offer == null || !offer.getOfferStatus().equals(OfferStatus.SELL))
     *         continue;
     *     PortfolioItemCardData card = ...get(offer.getItemId());
     *     if (card == null || card.getUnitBuyPrice() <= 0 ...) continue;
     *     return calculateProfitPerItem(itemId, offer.getPrice(),
     *                                   card.getUnitBuyPrice()) * offer.getTotalQuantity();
     *
     * **IT SKIPS EVERY NON-SELL OFFER**, so a buy offer contributes nothing,
     * and it reads the SAME `PortfolioItemCardData` the portfolio sums. So GE
     * expected is not a second pot: it is the money already listed, valued at
     * the price actually asked instead of Copilot’s post-tax estimate. The two
     * figures overlap on everything listed and adding them always overstates.
     *
     * So the split is published as a PARTITION OF THE UNREALISED PROFIT, on
     * exactly the boundary 2.105 drew for the values:
     *
     *     portfolio_ge_profit   + portfolio_hold_profit
     *       == portfolio_unrealised_profit
     *
     * exact by construction, because both are `getUnrealizedUnitProfit()`
     * times a share of one quantity. That identity is what lets the tracker
     * show one total with a breakdown instead of two numbers a reader is
     * invited to add up.
     *
     * THIS IS NOT A THIRD OPINION ON GE EXPECTED. `portfolio_ge_profit` is
     * Copilot’s post-tax estimate for the listed share; the slot total is the
     * asking price for the same share. They are two valuations of one holding
     * and are meant to differ slightly - which is informative, and is why
     * both stay. What must never happen is a SUM of them.
     *
     * One known asymmetry, left alone deliberately: `getProfitByItemName`
     * multiplies by `offer.getTotalQuantity()`, the whole offer including the
     * part already traded, while the portfolio counts only what is still
     * owned. So a half-filled sell offer is over-counted on the slot side.
     * That is Copilot’s arithmetic in Copilot’s helper; reimplementing it
     * here is how two numbers drift apart in silence (2.104). The tracker
     * prefers the portfolio side for totals and shows the slot side as the
     * asking-price view, which is the honest way round.
     */
    /**
     * 2.105 — the share of a tracked holding that is currently LISTED.
     *
     * Static and package-visible so `mlmCheck` can exercise the real thing
     * rather than a copy of it, which is the only way this arithmetic can be
     * proved: a re-implementation passes for whatever reason the original
     * fails.
     *
     * THE CLAMP IS THE WHOLE FUNCTION. An account can hold more of an item
     * than it has tracked in the portfolio - Copilot names that case
     * `getNotInPortfolioQuantity()` - so `runeliteGeQuantity` can exceed
     * `portfolioQuantity`. Unclamped, the hold share
     * `(portfolioQuantity - geShare)` goes NEGATIVE, and a negative hold
     * value subtracts from the amber band on the tracker's capital chart:
     * listing a big stack would make the money in use appear to FALL. The
     * untracked surplus is not this portfolio's money to account for.
     */
    static long portfolioGeShare(long geQty, long portfolioQty)
    {
        if (portfolioQty <= 0L) return 0L;
        return Math.min(Math.max(0L, geQty), portfolioQty);
    }

    /**
     * 2.105 — A HOLD AND A LISTING ARE THE SAME MONEY IN TWO PLACES, AND THE
     * CARD DATA ALREADY KNOWS WHICH.
     *
     * Josh: "occasionally an item will stay as a hold, even when its then
     * placed in the ge to be sold. so like a high value item of say 1mil will
     * show as a hold item and then in the ge when its being sold, its not
     * removed from the hold prediction."
     *
     * It is not removed because it has not been sold, and Copilot is right to
     * keep it: the profit is still unrealised. `portfolio_unrealised_profit`
     * and every row under it are therefore CORRECT and will not change. What
     * was missing is WHERE the quantity sits, and that is the whole of the
     * complaint — a 1m item waiting in the bank and the same item already
     * listed are the same number and two different situations.
     *
     * `PortfolioItemCardData` carries it. `runeliteGeQuantity` is built by
     * `PortfolioStateRS.buildGeQuantitiesByItemId()` from Copilot’s OWN offer
     * list — the unsold remainder of every SELL offer plus whatever is in the
     * collection box — so it means exactly "listed for sale right now" and
     * does NOT depend on the GE interface having been opened. Confirmed in
     * their source, and confirmed to exist by javap against the jar the
     * client actually loads (2.99: the hub serves a different build per
     * client version, so those are two different questions).
     *
     * THE SPLIT IS A PARTITION AND COPILOT’S OWN BANK METHOD IS NOT ONE.
     * `getPortfolioBankQuantity()` caps the bank share at the suggestion’s
     * bank quantity, so their three shares can add up to less than
     * `portfolioQuantity` — correct for the badge it drives ("is any of this
     * in the bank"), useless for splitting a value in two. So their raw
     * observations are published untouched and the GE share is clamped
     * `min(geQty, portfolioQuantity)` with everything else as the remainder.
     * GE first, because that is the share with independent evidence behind
     * it; the remainder is what is left over, which is the only honest thing
     * to call it.
     *
     * AND IT CHECKS ITSELF, like 2.104. `portfolio_ge_value` +
     * `portfolio_hold_value` must equal `portfolio_assets_value` from
     * Copilot’s own summary, because both are
     * postTaxSellUnitPrice * portfolioQuantity sliced two ways.
     * `portfolio_split_check` says `ok` or `mismatch:<delta>`.
     *
     * A SEPARATE FIELD, NOT THREE MORE COLUMNS ON `portfolio_items`. The
     * tracker reads that row’s numbers FROM THE END (`tail = len - 6`) so a
     * separator inside a name cannot shift them. Appending columns would
     * shift all six for any tracker older than this plugin — and the plugin
     * reaches the VMs on its own at each launch while the tracker is a
     * separate container deploy, so that skew is not hypothetical. Joined on
     * the item id, and every field here is a bare number, so this row has no
     * separator hazard at all.
     */
    private static final int PF_ITEM_CAP = 40;

    private String buildPortfolioItemsState()
    {
        String source;
        StringBuilder rows = new StringBuilder();
        int count = 0;
        long sum = 0L;
        int dropped = 0;
        // 2.105: the location split, accumulated in the SAME traversal. A
        // second pass over the map would be a second reflection walk per
        // write for data the first one already had in its hand.
        StringBuilder split = new StringBuilder();
        int splitCount = 0;
        long geValue = 0L, holdValue = 0L, geQtyTotal = 0L;
        // 2.106: the same boundary applied to the PROFIT, so the two halves
        // add up to portfolio_unrealised_profit rather than inviting a reader
        // to add the GE total to it.
        long geProfit = 0L, holdProfit = 0L;
        boolean geFieldMissing = false;

        try
        {
            Object portfolioState = getPortfolioState();
            // 2.144: THESE ARE TWO DIFFERENT FAULTS AND THEY WERE ONE WORD.
            // `no_copilot` sent Josh and me looking for a missing plugin on
            // 2026-12-06 while Copilot was loaded, running, and linking its
            // preferences perfectly — what was actually null was the
            // ProfitCalculator, because Copilot had deleted the field we
            // reached it through. The repair for "Copilot is not installed" and
            // the repair for "our route into Copilot has moved" have nothing in
            // common, so they must not share a label. The route is carried too,
            // so the feed says which hop failed rather than only that one did.
            if (copilotPlugin == null)         source = "no_copilot";
            else if (profitCalculator == null) source = "no_profitcalc:" + copilotProfitRoute;
            else if (portfolioState == null)   source = "no_state";
            else
            {
                Object mapObj = portfolioState.getClass()
                        .getMethod("getItemCardDataByItemId").invoke(portfolioState);
                if (!(mapObj instanceof java.util.Map)) source = "no_map";
                else
                {
                    java.util.Map<?, ?> rawMap = (java.util.Map<?, ?>) mapObj;

                    // Collect first, sort second. Only held rows are kept, so
                    // the sum below is over exactly what FC's own summary sums.
                    java.util.List<long[]>   nums  = new java.util.ArrayList<>();
                    java.util.List<String>   names = new java.util.ArrayList<>();
                    for (Object cardData : rawMap.values())
                    {
                        if (cardData == null) continue;
                        Class<?> cls = cardData.getClass();
                        if (!Boolean.TRUE.equals(safeInvokeBool(cardData, cls, "isInPortfolio"))) continue;

                        long qty = safeInvokeLong(cardData, cls, "getPortfolioQuantity");
                        if (qty <= 0) continue;   // isInPortfolio() IS qty>0, but never trust that twice

                        long profit = safeInvokeLong(cardData, cls, "portfolioUnrealizedProfit");

                        // ── 2.105: where is it? ──────────────────────────
                        Long geRaw   = safeInvokeLongOrNull(cardData, cls, "getRuneliteGeQuantity");
                        if (geRaw == null) geFieldMissing = true;
                        long geQty   = Math.max(0L, geRaw == null ? 0L : geRaw);
                        long invQty  = Math.max(0L, safeInvokeLong(cardData, cls, "getRuneliteInventoryQuantity"));
                        long bankQty = Math.max(0L, safeInvokeLong(cardData, cls, "getPortfolioBankQuantity"));
                        long unit    = safeInvokeLong(cardData, cls, "getPostTaxSellUnitPrice");
                        // Clamped so the two VALUES partition the holding.
                        // An account can hold MORE than it has tracked -
                        // getNotInPortfolioQuantity() is Copilot's name for
                        // that - and the untracked surplus is not this
                        // portfolio's money to account for.
                        long geShare = portfolioGeShare(geQty, qty);
                        // EVERY held row, never the capped subset, for the
                        // same reason the profit sum is: a cap is a runaway
                        // stop and must not move an arithmetic total.
                        geValue   += unit * geShare;
                        holdValue += unit * (qty - geShare);
                        geQtyTotal += geShare;
                        // getUnrealizedUnitProfit() is a boxed Long and may be
                        // null; safeInvokeLong gives 0 for that, which is what
                        // Copilot's own safeUnrealizedUnitProfit() does - so
                        // these two halves total portfolioUnrealizedProfit()
                        // exactly, including for an item with no estimate yet.
                        long unitProfit = safeInvokeLong(cardData, cls, "getUnrealizedUnitProfit");
                        geProfit   += unitProfit * geShare;
                        holdProfit += unitProfit * (qty - geShare);

                        nums.add(new long[]{
                                safeInvokeLong(cardData, cls, "getItemId"),
                                qty,
                                safeInvokeLong(cardData, cls, "getUnitBuyPrice"),
                                unit,
                                safeInvokeLong(cardData, cls, "getUnrealizedUnitProfit"),
                                profit,
                                safeInvokeLong(cardData, cls, "getHeldMinutes"),
                                // 7-9 ride along so the split can be emitted
                                // from the SORTED order below. They are NOT
                                // part of the portfolio_items row - see the
                                // fixed field count where it is written.
                                geQty, invQty, bankQty
                        });
                        names.add(safeInvokeName(cardData, cls));
                        sum += profit;            // summed over ALL held rows, never over the capped subset
                    }

                    // Sort both lists together by |profit| descending.
                    Integer[] order = new Integer[nums.size()];
                    for (int i = 0; i < order.length; i++) order[i] = i;
                    java.util.Arrays.sort(order, (a, b) ->
                            Long.compare(Math.abs(nums.get(b)[5]), Math.abs(nums.get(a)[5])));

                    for (Integer idx : order)
                    {
                        if (count >= PF_ITEM_CAP) { dropped++; continue; }
                        long[] n = nums.get(idx);
                        if (count > 0) rows.append('|');
                        rows.append(n[0]).append(':').append(names.get(idx));
                        // A FIXED SIX, not n.length. The tracker reads this
                        // row's numbers FROM THE END, so walking the whole
                        // array would append 2.105's three counts and shift
                        // every one of them for an older tracker - the exact
                        // breakage the separate split field exists to avoid.
                        for (int k = 1; k <= 6; k++) rows.append(':').append(n[k]);

                        // THE SAME FORTY. Emitted here rather than in map
                        // order so the split covers exactly the rows that are
                        // shown. Live feed, 2026-10-11: 76 items held against
                        // a cap of 40, so two differently-ordered lists of
                        // forty were forty DIFFERENT items - a shown row with
                        // no "listed" tag beside an unshown one that had it.
                        if (count > 0) split.append('|');
                        split.append(n[0]).append(':').append(n[7])
                             .append(':').append(n[8]).append(':').append(n[9]);
                        splitCount++;
                        count++;
                    }
                    source = nums.isEmpty() ? "empty" : "ok";
                }
            }
        }
        catch (Throwable t)
        {
            // A throw here must not reach onGameTick: the .txt write happens
            // after this and a frozen file is indistinguishable from a dead
            // plugin. Same reasoning as the 2.101 offer-price wrapper.
            source = "read_error:" + t.getClass().getSimpleName();
            rows.setLength(0);
            count = 0;
            sum = 0L;
            split.setLength(0);
            splitCount = 0;
            geValue = -1L; holdValue = -1L; geQtyTotal = 0L;
            geProfit = 0L; holdProfit = 0L;
        }

        // The self-check. getPortfolioSummary() is the number Josh already
        // sees on the dashboard; these rows have to add up to it.
        String check;
        long[] s = getPortfolioSummary();
        if (s == null)                 check = "no_summary";
        else if (s[1] == sum)          check = "ok";
        else                           check = "mismatch:" + (sum - s[1]);

        // 2.105: the split’s own self-check. ge_value + hold_value are
        // postTaxSellUnitPrice * portfolioQuantity cut in two, and
        // portfolio_assets_value is the same product uncut, so they have to
        // agree. A value split that does not add up to the total it came
        // from would look authoritative and be wrong - and this one feeds a
        // chart band and a cash floor, so it says so instead.
        String splitCheck;
        // NAMED, not folded into a zero. This is the one failure here that
        // produces a perfectly plausible answer: every holding in the amber
        // band, a split that still adds up, and no error anywhere.
        String splitSource = geFieldMissing ? "no_ge_field" : source;
        if (geFieldMissing)               splitCheck = "no_ge_field";
        else if (geValue < 0 || holdValue < 0)  splitCheck = "read_error";
        // 2.106: the profit halves must total the profit sum this method
        // already checked against Copilot's own unrealised figure. Chained
        // on purpose: if the two halves do not reconstruct the total, the
        // breakdown that replaces "GE expected plus holds" is itself wrong,
        // and a wrong breakdown is worse than the ambiguity it replaced.
        else if (geProfit + holdProfit != sum)
            splitCheck = "profit_mismatch:" + (geProfit + holdProfit - sum);
        else if (s == null)                splitCheck = "no_summary";
        else if (geValue + holdValue == s[3]) splitCheck = "ok";
        else                               splitCheck = "mismatch:" + (geValue + holdValue - s[3]);

        // 2.144: the ROUTE, published whether or not it worked. "field:...",
        // "typescan:...", "direct:..." and "no_holder_found" are four different
        // states and only the last is a fault; a typescan hit also says Copilot
        // renamed something and the fast path needs its new name adding.
        return "copilot_profitcalc_route=" + copilotProfitRoute + "\n"
                + "portfolio_items_source=" + source + "\n"
                + "portfolio_items_count=" + count + "\n"
                + "portfolio_items_dropped=" + dropped + "\n"
                + "portfolio_items_profit_sum=" + sum + "\n"
                + "portfolio_items_check=" + check + "\n"
                + "portfolio_items=" + rows + "\n"
                + "portfolio_split_source=" + splitSource + "\n"
                // -1 both, so a consumer cannot plot the amber band from a
                // reading this plugin could not actually take.
                + "portfolio_ge_value=" + (geFieldMissing ? -1L : geValue) + "\n"
                + "portfolio_hold_value=" + (geFieldMissing ? -1L : holdValue) + "\n"
                + "portfolio_ge_qty=" + geQtyTotal + "\n"
                // Unlike the VALUES these are signed and a loss is a real
                // reading, so -1 cannot mean "unknown" here. They are only
                // meaningful when the split itself is, which
                // portfolio_split_source already says.
                + "portfolio_ge_profit=" + geProfit + "\n"
                + "portfolio_hold_profit=" + holdProfit + "\n"
                + "portfolio_split_check=" + splitCheck + "\n"
                + "portfolio_item_split=" + split + "\n";
    }

    /**
     * The row separators are ':' and '|', so a name containing either would
     * silently shift every field after it - the same shape as the /filter
     * summary line that could not be parsed because an ordinary filter value
     * contained its punctuation. No OSRS item name holds these today; that is
     * not a reason to let one through tomorrow.
     */
    private String safeInvokeName(Object target, Class<?> cls)
    {
        try
        {
            Object v = cls.getMethod("getItemName").invoke(target);
            if (v == null) return "?";
            String n = v.toString().replace(':', ' ').replace('|', ' ').replace('\n', ' ').trim();
            return n.isEmpty() ? "?" : n;
        }
        catch (Throwable t) { return "?"; }
    }

    /**
     * v2.6 — Detect inventory items that are not tracked in the Flipping
     * Copilot portfolio. v2.7 — fixed to read each PortfolioItemCardData's
     * isInPortfolio flag rather than treating any map key as "tracked".
     * v2.8 — expanded tracking check (isInPortfolio | isPartiallyInPortfolio
     * | portfolioQuantity>0 | partial inventory coverage) and added per-item
     * diagnostic so we can see exactly what FC reports for each item still
     * in the alert list.
     *
     * Filters applied (in order, each one removes noise):
     *   • Empty slots
     *   • Coins (id 995) — never trackable as a portfolio item
     *   • Untradeable items — can't be flipped, would always show as
     *     untracked otherwise (quest items, untradeable gear, etc.)
     *   • Items where cardDataSaysTracked() returns true
     *
     * Output format:
     *   portfolio_known_item_count=N        — items FC has any record of
     *   portfolio_in_portfolio_count=N      — items FC considers tracked
     *   untracked_inv_count=2
     *   untracked_inv_list=5:1234:Rune sword|12:5678:Dragon dagger
     *   untracked_inv_card_data=5:1234:known=n:inPort=n:partial=n:portQty=0|12:5678:known=y:inPort=n:partial=n:portQty=0
     *
     * The list uses `|` as the row separator since OSRS item names can
     * legitimately contain commas (e.g. "Bow, dragon"). Within an alert
     * row, the three fields are slot:id:name in fixed order. Within a
     * card-data row, the fields are slot:id:known:inPort:partial:portQty.
     *
     * If the portfolio set can't be retrieved (Copilot disconnected, etc.)
     * we emit count=0 and an empty list so AHK doesn't spuriously flag
     * every item as untracked.
     */
    private String buildUntrackedInventoryState()
    {
        int[] counts = new int[2];
        java.util.Map<Integer, Object> cardDataByItemId = new java.util.HashMap<>();
        java.util.Set<Integer> trackedIds = getInPortfolioItemIds(counts, cardDataByItemId);

        // v2.12 — Suggestion-list IDs read for diagnostic only.
        // v2.9 unioned this into trackedIds; v2.12 reverted because the
        // list contains every item FC has ever tracked (including
        // ghost/disappeared portfolio entries), not just currently-in-
        // portfolio items. The canonical "is item X in the portfolio
        // RIGHT NOW" signal is cardData.isInPortfolio() — same as what
        // FC's InventorySlotTooltipDataProvider uses for tooltips.
        java.util.Set<Integer> suggestionIds = getPortfolioItemIdsFromSuggestion();

        if (trackedIds == null)
        {
            // Card-data path completely unavailable — emit a safe count=0
            // rather than false-flagging everything as untracked.
            trackedIds = new java.util.HashSet<>();
        }

        StringBuilder list = new StringBuilder();
        StringBuilder diag = new StringBuilder();
        int count = 0;
        for (int i = 0; i < 28; i++)
        {
            InventorySlot s = inventorySlots[i];
            int rawId = s.getItemId();
            if (rawId <= 0) continue;                      // empty slot
            if (rawId == 995) continue;                    // Coins (gp) — never a flip target

            // v2.11 — FC's portfolio stores the unnoted ID. Convert
            // the inventory ID before any portfolio comparison.
            int unnotedId = toUnnotedItemId(rawId);

            if (trackedIds.contains(unnotedId)) continue;  // FC has it marked as tracked (either source)

            // Untradeable items can't be flipped — skip so they don't
            // generate false alerts. Wrapped in try because ItemManager
            // can throw on freshly-loaded items in some edge cases.
            // Note: we check the RAW id here — itemManager handles the
            // noted/unnoted distinction itself for tradeable lookups.
            try
            {
                if (!itemManager.getItemComposition(rawId).isTradeable()) continue;
            }
            catch (Throwable ignored) { /* if we can't tell, include it */ }

            // Item is in the alert list — record what FC says about it.
            if (count > 0) { list.append('|'); diag.append('|'); }
            list.append(i + 1).append(':')
                    .append(rawId).append(':')
                    .append(s.getItemName());

            // Look up card-data using the UNNOTED id (FC's key).
            Object cardData = cardDataByItemId.get(unnotedId);
            boolean known    = cardData != null;
            boolean inPort   = false;
            boolean partial  = false;
            long    portQty  = 0L;
            if (known)
            {
                Class<?> cls = cardData.getClass();
                Boolean ip = safeInvokeBool(cardData, cls, "isInPortfolio");
                Boolean pp = safeInvokeBool(cardData, cls, "isPartiallyInPortfolio");
                inPort  = Boolean.TRUE.equals(ip);
                partial = Boolean.TRUE.equals(pp);
                portQty = safeInvokeLong(cardData, cls, "getPortfolioQuantity");
            }
            boolean suggPort = suggestionIds.contains(unnotedId);
            diag.append(i + 1).append(':')
                    .append(rawId).append(':')
                    .append("unnoted=").append(unnotedId).append(':')
                    .append("known=").append(known    ? 'y' : 'n').append(':')
                    .append("inPort=").append(inPort  ? 'y' : 'n').append(':')
                    .append("partial=").append(partial ? 'y' : 'n').append(':')
                    .append("portQty=").append(portQty).append(':')
                    .append("suggPort=").append(suggPort ? 'y' : 'n');
            count++;
        }
        return "portfolio_known_item_count=" + counts[0] + "\n"
                + "portfolio_in_portfolio_count=" + counts[1] + "\n"
                + "portfolio_suggestion_item_count=" + suggestionIds.size() + "\n"
                + "untracked_inv_count=" + count + "\n"
                + "untracked_inv_list="  + list  + "\n"
                + "untracked_inv_card_data=" + diag + "\n";
    }

    private Object invoke(Object obj, String methodName, Object... args) throws Exception
    {
        Class<?> cls = obj.getClass();
        while (cls != null)
        {
            for (Method m : cls.getDeclaredMethods())
            {
                if (m.getName().equals(methodName) && m.getParameterCount() == args.length)
                {
                    m.setAccessible(true);
                    return m.invoke(obj, args);
                }
            }
            cls = cls.getSuperclass();
        }
        throw new NoSuchMethodException(methodName + " not found on "
                + obj.getClass().getSimpleName());
    }

    // =======================================================================
    // 2.108 - SPELLBOOK, HIGH ALCHEMY AND SLAYER
    //
    // On BOTH state headers and NOT behind the Scene & Tiles gate, because
    // none of this reads the scene: it is varps, two cache tables and one
    // interface. The split 2.85 made for the game clock applies - there is no
    // filter here and nothing to gate, so a toggle whose only power would be
    // to make a free field absent is a way to break this silently. With none,
    // an absent slayer_state has exactly one meaning: a plugin below 2.108.
    //
    // THE TASK NAME IS NOT A LOOKUP TABLE. It comes out of the game's own
    // cache - DBTableID.SlayerTask and SlayerArea, the same rows RuneLite's
    // own Slayer plugin reads - so it cannot rot and cannot mislabel. Every
    // id below is a SYMBOL, which fails the BUILD on a rename rather than
    // matching nothing for ever.
    //
    // net.runelite.api.Varbits still carries a SUPERIOR_ENABLED = 5362, while
    // the gameval names for that feature are SLAYER_UNLOCK_SUPERIORMOBS =
    // 5358 and SLAYER_TOGGLEOFF_SUPERIORMOBS = 14825. Three numbers for one
    // question and the deprecated one matches neither, so it is not used
    // here, and both halves go out rather than one "enabled" flag: superiors
    // need the unlock bought AND the toggle left on.
    // =======================================================================

    private static final String SL_SUPERIOR_CHAT = "A superior foe has appeared";
    private static final int    SL_TASKID_BOSSES = 98;   // [proc,helper_slayer_current_assignment]
    private static final int    SL_SEEN_CAP      = 40;   // runaway stop, not a budget

    // The four spellbooks, each named by a spell only IT has. Verified live
    // on 2026-10-18 in Josh's own client: with the Widget Inspector's "hide
    // hidden" on, only the active book's spells are present under 218.3, and
    // HIGH_ALCHEMY sat at 218.47 exactly.
    private static final int[] SB_SIGNATURE = {
            InterfaceID.MagicSpellbook.HIGH_ALCHEMY,
            InterfaceID.MagicSpellbook.ICE_BARRAGE,
            InterfaceID.MagicSpellbook.VENGEANCE,
            InterfaceID.MagicSpellbook.WARD_OF_ARCEUUS,
    };
    private static final String[] SB_NAME = { "standard", "ancient", "lunar", "arceuus" };

    // Appended to the MERGED widget list so the high alch button travels the
    // SAME path as every other widget: one conversion to desktop pixels, one
    // _state vocabulary, and it appears in /widgets for free. A second
    // implementation computing its own coordinates is exactly how two numbers
    // that mean the same thing drift apart. Spelled FROM the symbol, so if
    // the component ever moves this string moves with it.
    // 2.121 - THE 28 INVENTORY SLOTS, ALWAYS PUBLISHED. Josh: "use widget
    // coordinates for everything going forwards if we have them with pixel
    // backups." The skiller has been clicking inventory slots off hardcoded
    // INVENTORY_SLOTS literals, which are only right at the resolution they
    // were measured at - and a widget id is durable across RESOLUTIONS,
    // which is exactly the axis a literal cannot cover.
    //
    // EACH SLOT IS A CHAIN, because the same slot lives in a different
    // interface depending on what is open: the inventory panel normally,
    // the bank side panel with the bank up, the GE side panel at the
    // exchange. First link with a real rectangle wins, and _resolved_by
    // says which - the only thing separating "the bank is open" from "the
    // id has moved".
    //
    // Spelled FROM the symbols, so a renamed component fails the BUILD
    // rather than matching nothing for ever.
    static String wgBuiltinInventory()
    {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 28; i++)
        {
            if (b.length() > 0) b.append(",");
            b.append("inv_").append(i + 1).append("=")
             .append(idPath(InterfaceID.Inventory.ITEMS)).append(".").append(i)
             .append("|")
             .append(idPath(InterfaceID.Bankside.ITEMS)).append(".").append(i)
             .append("|")
             .append(idPath(InterfaceID.GeOffersSide.ITEMS)).append(".").append(i);
        }
        return b.toString();
    }

    private static String idPath(int id)
    {
        return (id >>> 16) + "." + (id & 0xFFFF);
    }

    // ------------------------------------------------------------------
    // 2.137 - THE INTERFACE WIDGETS THE SUITE ACTUALLY CLICKS, BUILT IN.
    // ------------------------------------------------------------------
    // Josh, 2026-10-29: "The important widgets, all of the boxes, special
    // attack, all of the main ones we use, I want to be hard coded in. So they
    // are default ones, the widget box is only for odd extra ones i thought".
    //
    // Same terms as high_alch (2.108) and inv_1..28 (2.121): appended LAST and
    // only if that label is absent, so anything hand-written still wins and is
    // never reported as a duplicate rejection.
    //
    // THE LABELS ARE THE COORDINATES-INI'S OWN NAMES, deliberately. The skiller
    // and the emergency script already ask for Prayers_Protect_from_Magic,
    // Logout_Panel_Logout_X_Button, Bank_Bank_Deposit_Inventory and the rest by
    // exactly these strings. Built in under these names, this is a DROP-IN for
    // the list the calibrator used to have to push: no script changes, and a VM
    // nobody has ever calibrated resolves them anyway. Short names would have
    // been tidier and would have broken two scripts.
    //
    // EVERY ID IS A SYMBOL, and that is the varbit-4398 lesson paid forward.
    // Written as a number, 4398 compiled happily against a runelite-api that had
    // already DELETED the constant naming it, and the breakage arrived as a
    // flipper clicking the inventory in a loop. Written as a symbol, a component
    // renamed in a future client fails the BUILD with a name on it. All 29 were
    // verified against runelite-api-1.13.4 - the version all three VMs run - by
    // matching the packed group<<16|child value against the javap dump.
    //
    // THE SYMBOL NAMES ARE POSITIONAL AND THEY LOOK WRONG. STONE9 is Friends,
    // ICON7 is Clan, ICON8 is Account, PRAYER13 is Protect from Magic. They are
    // RIGHT: read live off Gumps-Credit on 2026-10-29, the drawn order of the
    // tab row is Combat 1218, Stats 1251, Quest 1284, Inventory 1317,
    // Equipment 1350, Prayer 1383, Magic 1416, FRIENDS 1449, ACCOUNT 1482,
    // CLAN 1515, Settings 1548, Emotes 1581, Music 1614. The client does not
    // draw them in id order. Do NOT "tidy" this mapping by name.
    static String wgBuiltinInterface()
    {
        StringBuilder b = new StringBuilder();

        // The 13 sidebar tabs. Listed in DRAWN order, so the comment above can
        // be checked against this list by eye.
        wgAdd(b, "UI_Tabs_Combat_Tab_Click_Box",    InterfaceID.ToplevelPreEoc.STONE0);
        wgAdd(b, "UI_Tabs_Stats_Tab_Click_Box",     InterfaceID.ToplevelPreEoc.STONE1);
        wgAdd(b, "UI_Tabs_Quest_Tab_Click_Box",     InterfaceID.ToplevelPreEoc.STONE2);
        wgAdd(b, "UI_Tabs_Inventory_Tab_Click_Box", InterfaceID.ToplevelPreEoc.STONE3);
        wgAdd(b, "UI_Tabs_Equipment_Tab_Click_Box", InterfaceID.ToplevelPreEoc.STONE4);
        wgAdd(b, "UI_Tabs_Prayer_Tab_Click_Box",    InterfaceID.ToplevelPreEoc.STONE5);
        wgAdd(b, "UI_Tabs_Magic_Tab_Click_Box",     InterfaceID.ToplevelPreEoc.STONE6);
        wgAdd(b, "UI_Tabs_Friends_Tab_Click_Box",   InterfaceID.ToplevelPreEoc.STONE9);
        wgAdd(b, "UI_Tabs_Account_Tab_Click_Box",   InterfaceID.ToplevelPreEoc.ICON8);
        wgAdd(b, "UI_Tabs_Clan_Tab_Click_Box",      InterfaceID.ToplevelPreEoc.ICON7);
        wgAdd(b, "UI_Tabs_Settings_Tab_Click_Box",  InterfaceID.ToplevelPreEoc.ICON11);
        wgAdd(b, "UI_Tabs_Emotes_Tab_Click_Box",    InterfaceID.ToplevelPreEoc.ICON12);
        wgAdd(b, "UI_Tabs_Music_Tab_Click_Box",     InterfaceID.ToplevelPreEoc.ICON13);

        // Orbs and compass.
        wgAdd(b, "Orbs_Prayer_Orb",                 InterfaceID.Orbs.PRAYER_ICON);
        wgAdd(b, "Orbs_Run_Orb",                    InterfaceID.Orbs.RUNENERGY_INDICATOR);
        wgAdd(b, "Orbs_Health_Orb",                 InterfaceID.Orbs.HEALTH_INDICATOR);
        wgAdd(b, "Compass_Compass_Click_Area",      InterfaceID.ToplevelPreEoc.COMPASSCLICK);

        // Logout. The INSETS are the calibrator's measured ones and they matter:
        // the logout button is a wide bar whose outer pixels are border, and the
        // X is a small glyph. @N keeps N% of the rect about its centre.
        wgAdd(b, "Logout_Panel_Logout_Button_Click_Area", InterfaceID.Logout.LOGOUT, 50);
        wgAdd(b, "Logout_Panel_Logout_X_Button",    InterfaceID.ToplevelPreEoc.STONE10, 80);

        // Grand Exchange. GeHistory.EXCHANGE is the button that returns FROM the
        // history screen, which is why the INI calls it the back button.
        wgAdd(b, "GE_Buttons_History_Exchange_Button", InterfaceID.GeOffers.HISTORY);
        wgAdd(b, "GE_Buttons_Exchange_Back_Button",    InterfaceID.GeHistory.EXCHANGE);

        // Bank. The X is a BRACKETED CHILD of the bank frame, index 11 - what the
        // Widget Inspector shows as 12.2[11] - not a component of its own.
        wgAddChild(b, "GE_Buttons_Bank_X_Button",   InterfaceID.Bankmain.FRAME, 11);
        wgAdd(b, "Bank_Bank_Deposit_Inventory",     InterfaceID.Bankmain.DEPOSITINV);

        // The six prayers the scripts switch.
        wgAdd(b, "Prayers_Protect_from_Magic",      InterfaceID.Prayerbook.PRAYER13);
        wgAdd(b, "Prayers_Protect_from_Missiles",   InterfaceID.Prayerbook.PRAYER14);
        wgAdd(b, "Prayers_Protect_from_Melee",      InterfaceID.Prayerbook.PRAYER15);
        wgAdd(b, "Prayers_Rigour",                  InterfaceID.Prayerbook.PRAYER17);
        wgAdd(b, "Prayers_Augury",                  InterfaceID.Prayerbook.PRAYER25);
        wgAdd(b, "Prayers_Piety",                   InterfaceID.Prayerbook.PRAYER27);

        return b.toString();
    }

    private static void wgAdd(StringBuilder b, String label, int id)
    {
        wgAdd(b, label, id, 100);
    }

    private static void wgAdd(StringBuilder b, String label, int id, int inset)
    {
        if (b.length() > 0) b.append(",");
        b.append(label).append("=").append(idPath(id));
        // 100 is omitted rather than written, so the list stays readable and an
        // older plugin - which would treat the whole "164.34@100" as an
        // unparseable id - still gets a usable list for everything unmodified.
        if (inset != 100) b.append("@").append(inset);
    }

    private static void wgAddChild(StringBuilder b, String label, int id, int index)
    {
        if (b.length() > 0) b.append(",");
        b.append(label).append("=").append(idPath(id)).append(".").append(index);
    }

    static final String WG_BUILTIN_HIGH_ALCH =
            "high_alch=" + (InterfaceID.MagicSpellbook.HIGH_ALCHEMY >>> 16)
                    + "." + (InterfaceID.MagicSpellbook.HIGH_ALCHEMY & 0xFFFF);

    // id -> name, learned by watching the two agree. Session-scoped on
    // purpose: a remembered pairing is only as good as the client build it
    // was seen on, and one tab open re-earns it.
    private final String[] sbLearned = new String[8];

    private volatile String spellbookBlock = "spellbook_state=no_reading_yet\n";
    private volatile String slayerBlock    = "slayer_state=no_reading_yet\n";
    private volatile String systemUpdateBlock = "system_update_state=no_reading_yet\n";   // 2.118
    private volatile String combatBlock = "player_combat_state=no_reading_yet\n";         // 2.119
    private long combatLastMs = 0;
    private String combatLastTarget = "";
    private String combatLastSource = "";

    private int    slLastCount  = -1;
    private int    slCountTick  = -1;
    private String slCountTask  = "";
    private boolean slCountSeen = false;
    private volatile String slSuperior   = "";
    private volatile long   slSuperiorMs = 0;
    private final java.util.LinkedHashSet<String> slSeen = new java.util.LinkedHashSet<>();
    private String slSeenTask = "";

    // Called from updateSceneState ABOVE the Scene & Tiles gate. Each half is
    // guarded separately: a throw in one must not blank the other, and a
    // blank that cannot say why is the 2.92 trap.
    private void updateSpellbookAndSlayer(boolean online)
    {
        try   { spellbookBlock = buildSpellbookBlock(online); }
        catch (Throwable t)
        { spellbookBlock = "spellbook_state=read_error:" + t.getClass().getSimpleName() + "\n"; }

        try   { slayerBlock = buildSlayerBlock(online); }
        catch (Throwable t)
        { slayerBlock = "slayer_state=read_error:" + t.getClass().getSimpleName() + "\n"; }

        try   { systemUpdateBlock = buildSystemUpdateBlock(online); }
        catch (Throwable t)
        { systemUpdateBlock = "system_update_state=read_error:" + t.getClass().getSimpleName() + "\n"
                            + "system_update_secs=-1\n"; }

        try   { combatBlock = buildCombatBlock(online); }
        catch (Throwable t)
        { combatBlock = "player_combat_state=read_error:" + t.getClass().getSimpleName() + "\n"
                      + "player_in_combat=false\n"; }

        try   { timersBlock = buildTimersBlock(online); }
        catch (Throwable t)
        { timersBlock = "timers_state=read_error:" + t.getClass().getSimpleName() + "\n"; }

        try   { extrasBlock = buildExtrasBlock(online); }
        catch (Throwable t)
        { extrasBlock = "extras_state=read_error:" + t.getClass().getSimpleName() + "\n"; }
    }

    // ---- the login screen's Ok button (2.118) -----------------------------
    //
    // THERE IS NO WIDGET FOR IT, and that is not a guess: asked with the
    // notice on screen, /widgettree answered "No interface tree exists while
    // logged out". The login screen is painted straight onto the canvas, so
    // the box can only ever come from geometry.
    //
    // The rule was MEASURED on 2026-10-20 at two very different window sizes
    // (3862x2110 and 2430x1218). The button came out 220x62 PHYSICAL pixels
    // in BOTH, so the dialog does not scale with the window, and its centre
    // sat on the canvas centre horizontally (predicted 1726, measured 1725).
    // Cross-checked against Josh hovering it: the cursor landed inside the
    // box found by the pixel scan.
    //
    // Published in CANVAS-LOGICAL units. Both measurements were taken at the
    // same DPI (1.5), so whether the dialog is fixed in logical or physical
    // pixels is NOT settled - login_ok_basis says so, and the canvas figures
    // used go out beside it so a reader on another DPI can check rather than
    // trust. A box that is wrong on an unwatched machine clicks the game
    // world, so this must not be quietly presented as universal.
    static final int LOGIN_OK_W   = 147;
    static final int LOGIN_OK_H   = 41;
    static final int LOGIN_OK_TOP = 281;

    // Static and package-visible so the checker calls the real arithmetic.
    // Returns null when the canvas cannot hold the dialog, rather than a
    // plausible rectangle off the top of the screen.
    static int[] loginOkRect(int canvasW, int canvasH)
    {
        if (canvasW <= 0 || canvasH <= 0) return null;
        if (canvasH < LOGIN_OK_TOP + LOGIN_OK_H) return null;
        if (canvasW < LOGIN_OK_W) return null;
        int x1 = (canvasW / 2) - (LOGIN_OK_W / 2);
        return new int[]{ x1, LOGIN_OK_TOP, x1 + LOGIN_OK_W, LOGIN_OK_TOP + LOGIN_OK_H };
    }

    private String buildLoginGeometryState()
    {
        int cw = 0, ch = 0;
        String src = "canvas";
        try
        {
            java.awt.Canvas cv = client.getCanvas();
            if (cv != null) { cw = cv.getWidth(); ch = cv.getHeight(); }
            else src = "no_canvas";
        }
        catch (Throwable t) { src = "read_error:" + t.getClass().getSimpleName(); }

        // Read LIVE here, not from the per-tick cache. GameTick does not fire
        // while logged out, so every cached canvas figure is frozen at
        // whatever it was when the session ended - measured 2026-10-20, the
        // feed still said 2288x1370 after the window had been shrunk. A click
        // computed from those would aim at a window that is no longer there.
        int[] r = (cw > 0 && ch > 0) ? loginOkRect(cw, ch) : null;
        if (r == null)
        {
            return "login_ok_state=" + (src.startsWith("read_error") ? src
                                        : (cw > 0 ? "canvas_too_small" : src)) + "\n"
                 + "login_ok_x1=-1\nlogin_ok_y1=-1\nlogin_ok_x2=-1\nlogin_ok_y2=-1\n"
                 + "login_ok_canvas_w=" + cw + "\n"
                 + "login_ok_canvas_h=" + ch + "\n"
                 + "login_ok_basis=none\n";
        }
        return "login_ok_state=ok\n"
             + "login_ok_x1=" + r[0] + "\n"
             + "login_ok_y1=" + r[1] + "\n"
             + "login_ok_x2=" + r[2] + "\n"
             + "login_ok_y2=" + r[3] + "\n"
             + "login_ok_canvas_w=" + cw + "\n"
             + "login_ok_canvas_h=" + ch + "\n"
             + "login_ok_basis=measured_2026_10_20_two_window_sizes_same_dpi\n";
    }

    private String buildSpellbookState() { return spellbookBlock; }
    private String buildSlayerState()    { return slayerBlock; }
    // ===================================================================
    // 2.123 - TIMERS AND BUFFS
    //
    // Josh, 2026-10-22: "we currently see when the stats drop back to the
    // base stats to know when the boost has ran out. But runelite exposes
    // [Timers & Buffs]... goading potion timer, devine potion timer, imbued
    // heart timer, cannon timer (along with cannon information about when it
    // breaks down or how many cannon balls in it), pick pocket stun timer."
    //
    // WATCHING THE STAT FALL BACK IS A LAGGING SIGNAL AND IT CANNOT PLAN.
    // It says the boost HAS gone, never that it is about to, so a module can
    // only ever react. These varbits say how much is left, which is what a
    // "keep the goading potions going" tick box actually needs.
    //
    // EVERY ID IS A SYMBOL, NEVER A LITERAL. The table below pairs a name
    // with a gameval constant, so a rename in a future runelite-api fails
    // the BUILD rather than reading the wrong varbit for ever - which is the
    // whole lesson of varbit 4398 (2.100).
    //
    // AND THE UNIT IS MEASURED, NOT ASSUMED. A varbit called _TIMER could
    // count ticks, seconds, or steps of some other size, and guessing would
    // produce a confident countdown describing nothing. So the plugin WATCHES
    // one: it records the game ticks between two consecutive single-step
    // decrements and publishes that as tmr_<name>_ticks_per_step. Until it
    // has seen one, the step is -1 and the eta is withheld. Same call as
    // mlm_eta_source and the game clock publishing its raw intervals.
    private static final Object[][] TIMER_VARBITS = {
        { "goading",           VarbitID.GOADING_POTION_TIMER },
        { "imbued_heart",      VarbitID.IMBUED_HEART_TIMER },
        { "divine_combat",     VarbitID.DIVINECOMBAT_POTION_TIME },
        { "divine_bastion",    VarbitID.DIVINEBASTION_POTION_TIME },
        { "divine_battlemage", VarbitID.DIVINEBATTLEMAGE_POTION_TIME },
        { "divine_attack",     VarbitID.DIVINEATTACK_POTION_TIME },
        { "divine_strength",   VarbitID.DIVINESTRENGTH_POTION_TIME },
        { "divine_defence",    VarbitID.DIVINEDEFENCE_POTION_TIME },
        { "divine_range",      VarbitID.DIVINERANGE_POTION_TIME },
        { "divine_magic",      VarbitID.DIVINEMAGIC_POTION_TIME },
        // 2.124 - the rest of what the game actually counts down.
        { "antifire",          VarbitID.ANTIFIRE_POTION },
        { "super_antifire",    VarbitID.SUPER_ANTIFIRE_POTION },
        { "stamina",           VarbitID.STAMINA_DURATION },
        { "magic_imbue",       VarbitID.MAGIC_IMBUE_ACTIVE },
        { "overload_raids",    VarbitID.RAIDS_OVERLOAD_TIMER },
        { "overload_nmz",      VarbitID.NZONE_OVERLOAD_POTION_EFFECTS },
    };

    // 2.124 - THE SKILLS WHOSE BOOST IS WORTH WATCHING. Combat plus the two
    // that drain on their own, so one block answers "am I still boosted".
    private static final Skill[] BOOST_SKILLS = {
        Skill.ATTACK, Skill.STRENGTH, Skill.DEFENCE,
        Skill.RANGED, Skill.MAGIC, Skill.HITPOINTS, Skill.PRAYER,
    };

    // One timer's observations, carried across ticks on the client thread.
    private static final class TimerObs
    {
        int last          = -1;   // previous raw reading
        int lastChangeTick = -1;  // game tick it last moved
        int ticksPerStep  = -1;   // MEASURED, -1 until a clean step is seen
        int peak          = -1;   // the largest value this session
        boolean witnessed = false;
    }
    private final java.util.Map<String, TimerObs> timerObs = new java.util.HashMap<>();
    private volatile String timersBlock = "timers_state=no_reading_yet\n";
    private volatile long   timersStampMs = 0;
    // 2.125 - from RuneLite's own GameTimer enum, read with javap:
    // CANNON = 25 MINUTES, CANNON_REPAIR = 10 MINUTES, at 600ms a tick.
    private static final int CANNON_LIFESPAN_TICKS = 2500;
    private static final int CANNON_REPAIR_TICKS   = 1000;
    private int     cannonPlacedTick    = -1;   // 2.124
    private boolean cannonSeenFromStart = false;
    private boolean cannonFirstLook     = true;

    // The pickpocket stun has NO varbit - checked, and the only thing in the
    // API is the graphic. So it is read off the player as a spot animation
    // and its LENGTH is measured here rather than looked up.
    private boolean stunNow = false;
    private int     stunTicks = 0;
    private int     stunLastTicks = -1;
    private boolean stunWitnessed = false;

    private String buildTimersBlock(boolean online)
    {
        StringBuilder sb = new StringBuilder(1024);
        if (!online)
        {
            sb.append("timers_state=offline\n");
            timersStampMs = System.currentTimeMillis();
            return sb.toString();
        }
        sb.append("timers_state=live\n");

        int now;
        try { now = client.getTickCount(); } catch (Throwable t) { now = -1; }

        for (Object[] row : TIMER_VARBITS)
        {
            String name = (String)  row[0];
            int    vb   = (Integer) row[1];
            String k    = "tmr_" + name + "_";
            sb.append(k).append("varbit=").append(vb).append("\n");

            int raw;
            try { raw = client.getVarbitValue(vb); }
            catch (Throwable t)
            {
                // A varbit the game has DELETED throws; it does not return
                // zero (2.100). Naming it is the difference between minutes
                // and a morning.
                sb.append(k).append("state=unreadable:")
                  .append(t.getClass().getSimpleName()).append("\n");
                sb.append(k).append("raw=-1\n");
                sb.append(k).append("ticks_per_step=-1\n");
                sb.append(k).append("eta_ticks=-1\n");
                sb.append(k).append("witnessed=false\n");
                continue;
            }

            TimerObs o = timerObs.get(name);
            if (o == null) { o = new TimerObs(); timerObs.put(name, o); }

            // 2.124 - THE FIRST READ IS NOT A MOVEMENT, AND 2.123 COUNTED IT
            // AS ONE. o.last starts at -1, so the very first reading was
            // always "different" and flipped witnessed to true - which is the
            // whole field defeated, because its only job is to separate "this
            // number has moved" from "this might not even be the right
            // varbit". Caught by reading the live feed: an INACTIVE goading
            // potion reported witnessed=true seconds after a restart.
            boolean firstRead = (o.last < 0);
            if (raw != o.last)
            {
                // ONLY A CLEAN SINGLE STEP MEASURES THE UNIT. A jump from 0
                // to full is a potion being drunk, and a multi-step fall is
                // two steps we did not see separately - neither says how long
                // one step takes, and averaging them in would invent a number.
                if (!firstRead && o.lastChangeTick >= 0 && now >= 0
                    && raw == o.last - 1)
                {
                    int gap = now - o.lastChangeTick;
                    if (gap > 0 && gap <= 200) o.ticksPerStep = gap;
                }
                o.last           = raw;
                o.lastChangeTick = now;
                if (!firstRead) o.witnessed = true;
            }
            if (raw > o.peak) o.peak = raw;

            sb.append(k).append("raw=").append(raw).append("\n");
            sb.append(k).append("state=").append(raw > 0 ? "active" : "inactive").append("\n");
            sb.append(k).append("peak=").append(o.peak).append("\n");
            // NEVER WATCH A NUMBER YOU HAVE NOT SEEN MOVE (the
            // mlm_sack_witnessed rule). A varbit that reads 0 all session is
            // indistinguishable from one that is not the right varbit at all.
            sb.append(k).append("witnessed=").append(o.witnessed).append("\n");
            sb.append(k).append("ticks_per_step=").append(o.ticksPerStep).append("\n");
            sb.append(k).append("eta_ticks=")
              .append(o.ticksPerStep > 0 && raw > 0 ? (raw * o.ticksPerStep) : -1)
              .append("\n");
        }

        // The operator can switch the on-screen duration off, and if that
        // also empties the varbit then a 0 needs to say which kind of 0 it
        // is - the blank saying why, again.
        try
        {
            sb.append("tmr_goading_display_disabled=")
              .append(client.getVarbitValue(VarbitID.BUFF_GOADING_POTION_DURATION_DISABLED))
              .append("\n");
        }
        catch (Throwable ignored) { sb.append("tmr_goading_display_disabled=-1\n"); }

        // These say WHICH antifire is up, which a duration alone cannot.
        appendVarbitPlain(sb, "tmr_antifire_type",          VarbitID.BUFF_ANTIFIRE_TYPE);
        appendVarbitPlain(sb, "tmr_antifire_superior_type", VarbitID.BUFF_SUPERIOR_ANTIFIRE_TYPE);
        appendVarbitPlain(sb, "tmr_stamina_active",         VarbitID.STAMINA_ACTIVE);
        appendVarbitPlain(sb, "tmr_overload_raids_tier",    VarbitID.RAIDS_OVERLOAD_TIER);

        appendBoostBlock(sb);
        appendPoisonBlock(sb);
        appendCannonBlock(sb);
        appendStunBlock(sb);

        timersStampMs = System.currentTimeMillis();
        return sb.toString();
    }

    private void appendVarbitPlain(StringBuilder sb, String key, int vb)
    {
        int v;
        try { v = client.getVarbitValue(vb); } catch (Throwable t) { v = -1; }
        sb.append(key).append("=").append(v).append("\n");
    }

    // ---- ordinary potions: THERE IS NO TIMER, SO THE DELTA IS THE ANSWER --
    //
    // Josh asked for every combat potion, "both devine and not". Half of that
    // does not exist and the feed has to say so rather than quietly omit it:
    // searched the whole of VarbitID and there is NO duration varbit for an
    // ordinary attack/strength/defence/ranging/magic/combat potion. Every
    // near match is a DIVINE one, a league task, or a POTIONSTORE dose count.
    //
    // That is not a gap in RuneLite, it is how the game works. A divine potion
    // HOLDS the boost for a fixed time, so the server stores a countdown. An
    // ordinary one has no duration at all - the boost drains one level a
    // minute - so there is nothing to store and nothing to read.
    //
    // What IS readable is the boost itself. boosted minus real is non-zero
    // while any boost remains and reaches zero when it has gone, for every
    // potion that exists, divine or not. It is also a LEADING signal for the
    // last level, which watching the stat snap back to base never was.
    private void appendBoostBlock(StringBuilder sb)
    {
        int boosted = 0;
        for (Skill sk : BOOST_SKILLS)
        {
            String n = sk.getName().toLowerCase();
            int real = -1, now = -1;
            try { real = client.getRealSkillLevel(sk);    } catch (Throwable ignored) { }
            try { now  = client.getBoostedSkillLevel(sk); } catch (Throwable ignored) { }
            int delta = (real >= 0 && now >= 0) ? (now - real) : 0;
            sb.append("boost_").append(n).append("_real=").append(real).append("\n");
            sb.append("boost_").append(n).append("_now=").append(now).append("\n");
            sb.append("boost_").append(n).append("_delta=").append(delta).append("\n");
            if (delta > 0) boosted++;
        }
        // A DRAINED stat reads negative here and that is not a boost. Counting
        // it as one would make "am I still boosted" true while standing in a
        // dragon's breath, so only positives count.
        sb.append("boost_skills_up=").append(boosted).append("\n");
        sb.append("boost_source=boosted_minus_real\n");
    }

    // ---- poison and venom ------------------------------------------------
    //
    // ANTI-VENOM HAS NO TIMER VARBIT OF ITS OWN. The whole thing lives in one
    // SIGNED varp - net.runelite.api.VarPlayer.POISON - where a positive
    // value means poisoned, a negative one means immune (that IS the
    // anti-poison / anti-venom countdown) and zero means neither.
    //
    // So the sign is the state and the magnitude is the clock, which is why
    // this cannot be published as a plain number: a reader seeing "-18" and
    // assuming it meant damage would have it exactly backwards.
    //
    // NO DAMAGE FIGURE AND NO SECONDS ARE DERIVED. The conversions are not
    // something this plugin has measured, and a plausible-looking number
    // nobody checked is the failure this repo keeps paying for. The raw value
    // and the state go out; the immunity is handed to the same measuring
    // machinery as the potions so its unit gets established by observation.
    private void appendPoisonBlock(StringBuilder sb)
    {
        int raw;
        try { raw = client.getVarpValue(net.runelite.api.VarPlayer.POISON); }
        catch (Throwable t)
        {
            sb.append("poison_state=unreadable:").append(t.getClass().getSimpleName()).append("\n");
            sb.append("poison_raw=0\n");
            return;
        }
        sb.append("poison_raw=").append(raw).append("\n");
        sb.append("poison_state=")
          .append(raw > 0 ? "poisoned" : (raw < 0 ? "immune" : "clear"))
          .append("\n");
        sb.append("poison_source=varp:").append(net.runelite.api.VarPlayer.POISON).append("\n");
        appendVarbitPlain(sb, "poison_type", VarbitID.POISON_TYPE);

        // The immunity magnitude, timed the same way a potion is.
        trackStep("poison_immunity", raw < 0 ? -raw : 0, sb);
    }

    // The step-timing machinery, lifted out of the varbit loop so anything
    // with a countdown can use it - the poison immunity is not a varbit but
    // it decrements like one.
    private void trackStep(String name, int raw, StringBuilder sb)
    {
        int now;
        try { now = client.getTickCount(); } catch (Throwable t) { now = -1; }
        TimerObs o = timerObs.get(name);
        if (o == null) { o = new TimerObs(); timerObs.put(name, o); }
        boolean firstRead = (o.last < 0);
        if (raw != o.last)
        {
            if (!firstRead && o.lastChangeTick >= 0 && now >= 0 && raw == o.last - 1)
            {
                int gap = now - o.lastChangeTick;
                if (gap > 0 && gap <= 200) o.ticksPerStep = gap;
            }
            o.last           = raw;
            o.lastChangeTick = now;
            if (!firstRead) o.witnessed = true;
        }
        if (raw > o.peak) o.peak = raw;
        String k = "tmr_" + name + "_";
        sb.append(k).append("raw=").append(raw).append("\n");
        sb.append(k).append("witnessed=").append(o.witnessed).append("\n");
        sb.append(k).append("ticks_per_step=").append(o.ticksPerStep).append("\n");
        sb.append(k).append("eta_ticks=")
          .append(o.ticksPerStep > 0 && raw > 0 ? (raw * o.ticksPerStep) : -1)
          .append("\n");
    }

    // ---- the cannon -------------------------------------------------------
    //
    // THE BALL COUNT IS NOT RESOLVED AND THIS SAYS SO. Two names in the same
    // runelite-api disagree about varp 3:
    //
    //     net.runelite.api.VarPlayer.CANNON_AMMO        = 3
    //     net.runelite.api.gameval.VarPlayerID.ROCKTHROWER = 3
    //
    // and gameval puts MCANNON at 0, MCANNONMULTI at 1, DROPCANNON at 2 and
    // OWNEDMCANNON at 4. One of those labels is wrong and no amount of
    // reading constants settles which. Picking one and publishing it as
    // "cannon_ammo" is exactly the confident-wrong-number this repo keeps
    // paying for.
    //
    // So all five candidates go out LABELLED, the way /geoffer scans for a
    // price the operator already knows (2.102). Set up a cannon with a known
    // number of balls, read /timers once, and the varp that equals the count
    // is the ammo - then this becomes one named field and the scan comes out.
    private void appendCannonBlock(StringBuilder sb)
    {
        // 2.124 - MEASURED AND SETTLED. 2.123 published five candidate varps
        // because two names in the SAME jar disagreed about varp 3:
        // VarPlayer.CANNON_AMMO = 3 against gameval ROCKTHROWER = 3. Josh set
        // a cannon up with 45 balls on 2026-10-22 and varp 3 read exactly 45,
        // so the LEGACY name is the correct one and gameval's is stale. The
        // scan has done its job and comes out.
        //
        // Two more fell out of the same reading, neither of which was being
        // looked for: varp 2 stepped 0-1-2-3-4 as he assembled the thing
        // (CANNON_STATE, the setup stage) and varp 4 held a packed location
        // (CANNON_COORD). Legacy names right three times out of three.
        //
        // The symbols are used, never the numbers 2/3/4, so a rename fails the
        // BUILD rather than reading someone else's varp for ever.
        sb.append("cannon_ammo_source=varp_measured_45_balls_2026_10_22\n");
        appendVarpPlain(sb, "cannon_ammo",  net.runelite.api.VarPlayer.CANNON_AMMO);
        appendVarpPlain(sb, "cannon_stage", net.runelite.api.VarPlayer.CANNON_STATE);
        appendVarpPlain(sb, "cannon_coord", net.runelite.api.VarPlayer.CANNON_COORD);

        // These ARE named unambiguously, so they are published as themselves.
        final Object[][] bits = {
            { "decayed",       VarbitID.MCANNON_DECAYED },
            { "balltype",      VarbitID.MCANNON_BALLTYPE },
            { "last_balltype", VarbitID.MCANNON_LAST_BALLTYPE },
            { "safety_on",     VarbitID.MCANNON_SAFETY_ON },
            { "setup_time",    VarbitID.MCANNON_SETUPTIME },
        };
        for (Object[] b : bits)
        {
            int v;
            try { v = client.getVarbitValue((Integer) b[1]); } catch (Throwable t) { v = -1; }
            sb.append("cannon_").append(b[0]).append("=").append(v).append("\n");
        }

        // ---- how long it has left -------------------------------------
        //
        // NOTHING IN THE GAME COUNTS THIS DOWN, and that was measured rather
        // than assumed: across a full recording cannon_setup_time rose while
        // the cannon was being ASSEMBLED and then froze at 362616, and
        // decayed / balltype / safety_on never left 0. So MCANNON_SETUPTIME is
        // a stamp, not a timer, and the remaining life has to be timed here.
        //
        // THE LIFESPAN ITSELF IS NOT BAKED IN. Josh read 24.36 min and then
        // 23:50 off RuneLite, both consistent with 25 minutes from the moment
        // the stage reached 4 - but consistent-with is not measured, so the
        // age goes out and the lifespan stays unmeasured until a cannon is
        // watched all the way to the end. A 25-minute constant published now
        // would be a guess wearing a number.
        int stage;
        try { stage = client.getVarpValue(net.runelite.api.VarPlayer.CANNON_STATE); }
        catch (Throwable t) { stage = -1; }
        int now;
        try { now = client.getTickCount(); } catch (Throwable t) { now = -1; }

        if (stage <= 0)
        {
            // Taken down or never placed - forget the placement so the next
            // one is timed from its own start rather than inheriting this one.
            cannonPlacedTick = -1;
        }
        else if (cannonPlacedTick < 0 && now >= 0)
        {
            cannonPlacedTick = now;
        }
        if (cannonFirstLook)
        {
            cannonFirstLook = false;
            cannonSeenFromStart = (stage > 0);
        }
        sb.append("cannon_placed_tick=").append(cannonPlacedTick).append("\n");
        sb.append("cannon_age_ticks=")
          .append((cannonPlacedTick >= 0 && now >= 0) ? (now - cannonPlacedTick) : -1)
          .append("\n");
        // IT MAY HAVE BEEN DOWN BEFORE WE LOOKED. A cannon already placed when
        // the plugin started is timed from first sight, not from placement, so
        // the age is a floor and the feed says which kind of number it is -
        // the same distinction as mlm_dep_N_timed_from.
        sb.append("cannon_age_source=")
          .append(cannonSeenFromStart ? "first_sight_not_placement" : "placement")
          .append("\n");

        // 2.125 - THE LIFESPAN, LOOKED UP RATHER THAN WAITED FOR.
        //
        // Josh: "all of this information is in the runelite cannon and boosts
        // information plugins, cant we just look up that?" He is right and it
        // should have been the FIRST move, not the last - this repo already
        // has the rule (read the third-party plugin's source when the game
        // moves under both of you) and I measured instead, which cost him
        // setting a cannon up.
        //
        // Read out of the compiled client with javap, which is the authority
        // the same way the installed Copilot jar was for 2.104:
        //   GameTimer.CANNON        = 25 MINUTES = 2500 ticks
        //   GameTimer.CANNON_REPAIR = 10 MINUTES = 1000 ticks
        // and his two readings off RuneLite (24.36 then 23:50) are the first
        // of those counting down.
        //
        // THE SOURCE IS NAMED IN THE FEED, not just in this comment, because
        // a constant lifted from someone else's code is only as current as
        // their code - and 2.99 established the hub serves a different build
        // per client version. A consumer that knows where the number came
        // from can distrust it; one handed a bare 2500 cannot.
        sb.append("cannon_lifespan_ticks=").append(CANNON_LIFESPAN_TICKS).append("\n");
        sb.append("cannon_repair_ticks=").append(CANNON_REPAIR_TICKS).append("\n");
        sb.append("cannon_lifespan_source=runelite_gametimer_cannon_25min\n");

        // Remaining life, but ONLY when the placement moment is genuinely
        // known. A cannon already down when the plugin started was timed from
        // first sight, so its age is a floor and an eta built on it would
        // read LONGER than the truth - the dangerous direction. -1 there.
        int age = (cannonPlacedTick >= 0 && now >= 0) ? (now - cannonPlacedTick) : -1;
        sb.append("cannon_eta_ticks=")
          .append((age >= 0 && !cannonSeenFromStart && stage > 0)
                  ? Math.max(0, CANNON_LIFESPAN_TICKS - age) : -1)
          .append("\n");

        // THE BROKEN FLAG IS CONFIRMED, not a candidate. RuneLite's own
        // CannonPlugin does, in onVarbitChanged bytecode:
        //     sipush 13672 ... putfield cannonDecayed
        // which is exactly the varbit published as cannon_decayed above. It
        // read 0 throughout Josh's run because the cannon never broke, which
        // is the right answer and not a missing one. 2.124 called this
        // unproven and wanted three witnesses; one authoritative source beat
        // all three.
        sb.append("cannon_broken_source=runelite_cannonplugin_varbit_13672\n");
    }

    private void appendVarpPlain(StringBuilder sb, String key, int vp)
    {
        int v;
        try { v = client.getVarpValue(vp); } catch (Throwable t) { v = -1; }
        sb.append(key).append("=").append(v).append("\n");
    }

    // ---- the pickpocket stun ---------------------------------------------
    //
    // NO VARBIT EXISTS FOR THIS. Checked across VarbitID and VarPlayerID: the
    // only stun entries are unrelated (BARBASSAULT_EGGCOUNT_STUN,
    // BUFF_SIRE_STUN_DURATION_DISABLED, FOSSIL_ACTIVITY_STUNTARMONSTER). What
    // the API does expose is the graphic, SpotanimID.STUNNED_THIEVING, and
    // Actor.hasSpotAnim - so this is a BOOLEAN with a measured length rather
    // than a countdown, and the feed says so instead of implying a timer it
    // does not have.
    private void appendStunBlock(StringBuilder sb)
    {
        boolean on = false;
        try
        {
            net.runelite.api.Player me = client.getLocalPlayer();
            if (me != null) on = me.hasSpotAnim(SpotanimID.STUNNED_THIEVING);
        }
        catch (Throwable ignored) { }

        if (on)
        {
            stunTicks = stunNow ? stunTicks + 1 : 1;
            stunNow = true;
            stunWitnessed = true;
        }
        else
        {
            // The length is only known once it ENDS, so it is recorded on the
            // falling edge and republished every tick after - the same shape
            // as mlm_flight_last_ticks keeping the real delivery time
            // checkable against the constant.
            if (stunNow) stunLastTicks = stunTicks;
            stunNow = false;
            stunTicks = 0;
        }
        sb.append("pickpocket_stunned=").append(stunNow).append("\n");
        sb.append("pickpocket_stun_ticks=").append(stunTicks).append("\n");
        sb.append("pickpocket_stun_last_ticks=").append(stunLastTicks).append("\n");
        sb.append("pickpocket_stun_witnessed=").append(stunWitnessed).append("\n");
        sb.append("pickpocket_stun_source=spotanim:STUNNED_THIEVING\n");
    }

    // ===================================================================
    // 2.126 - THE THREE THINGS THAT WERE GENUINELY MISSING
    //
    // Josh asked which built-in RuneLite plugins were worth having. Checking
    // first killed most of the list: the VITALS block already covers run
    // energy and special attack (vit_run_percent, vit_spec_percent), and the
    // rune pouch is already merged into the inventory tally, so nature runes
    // inside a pouch have always counted for high alch. I was about to report
    // three gaps that did not exist, having searched for "run_energy" instead
    // of the "vit_" prefix the feed actually uses.
    //
    // These three are real:
    //   1. the SELECTED attack style - nothing published it, so a module
    //      that sets the style could never confirm it took;
    //   2. the TARGET'S health - the slayer gate cannot decide "finish this
    //      one or switch" without it;
    //   3. a RANDOM EVENT standing next to an unattended account.
    private volatile String extrasBlock = "extras_state=no_reading_yet\n";

    // RuneLite's own random-event NPC ids, read out of
    // RandomEventPlugin's bytecode (client-1.13.3.jar) rather than a wiki
    // page. THIS IS A COPIED TABLE AND THEREFORE ROTS - the feed names the
    // client version it came from so a reader can tell how stale it may be,
    // and random_event_npc carries the NAME so a human can see an event this
    // list has never heard of even when the id check misses it.
    private static final java.util.Set<Integer> RANDOM_EVENT_NPCS =
        new java.util.HashSet<>(java.util.Arrays.asList(
            150, 307, 314, 322, 326, 327, 375, 376, 380, 390,
            5426, 5429, 5436, 5437, 5438, 5439, 5440, 5441, 5510,
            6738, 6743, 6744, 6746, 6747, 6748, 6749, 6750, 6751,
            6752, 6753, 6754, 6755, 12551, 12552));

    private String buildExtrasBlock(boolean online)
    {
        StringBuilder sb = new StringBuilder(512);
        if (!online)
        {
            sb.append("extras_state=offline\n");
            return sb.toString();
        }
        sb.append("extras_state=live\n");

        // ---- the selected attack style ----------------------------------
        //
        // The INDEX is published, not a name, because what index 0..3 MEANS
        // depends on the weapon - a scimitar's 2 is not a bow's 2. A name
        // here would be a lookup table of every weapon class, and it would
        // mislabel rather than fail loudly. The index is enough for the job
        // Josh asked for: set the style, then CONFIRM it took.
        int style;
        try { style = client.getVarpValue(net.runelite.api.VarPlayer.ATTACK_STYLE); }
        catch (Throwable t) { style = -1; }
        sb.append("attack_style_index=").append(style).append("\n");
        sb.append("attack_style_source=varp:")
          .append(net.runelite.api.VarPlayer.ATTACK_STYLE).append("\n");

        // ---- the target's health ----------------------------------------
        //
        // getHealthRatio() is -1 UNTIL THE TARGET HAS TAKEN A HIT, so -1 here
        // means "not known yet", never "dead". A consumer reading 0 for
        // unknown would switch target off a monster at full health.
        String tName = "";
        int ratio = -1, scale = -1, pct = -1;
        try
        {
            net.runelite.api.Player me = client.getLocalPlayer();
            net.runelite.api.Actor t = (me == null) ? null : me.getInteracting();
            if (t != null)
            {
                tName = t.getName() == null ? "" : t.getName();
                ratio = t.getHealthRatio();
                scale = t.getHealthScale();
                if (ratio >= 0 && scale > 0) pct = (int) Math.round(ratio * 100.0 / scale);
            }
        }
        catch (Throwable ignored) { }
        sb.append("target_name=").append(sanitiseValue(tName)).append("\n");
        sb.append("target_hp_ratio=").append(ratio).append("\n");
        sb.append("target_hp_scale=").append(scale).append("\n");
        sb.append("target_hp_percent=").append(pct).append("\n");

        // ---- a random event, standing next to an unattended account -----
        //
        // The test is RuneLite's own: an NPC from their list whose
        // getInteracting() is the local player. The interaction half matters -
        // these ids also appear as ordinary scenery NPCs, and flagging one
        // across the room would cry wolf on every pass.
        int reId = -1;
        String reName = "";
        try
        {
            net.runelite.api.Player me = client.getLocalPlayer();
            if (me != null)
                for (NPC n : client.getTopLevelWorldView().npcs())
                {
                    if (n == null || n.getInteracting() != me) continue;
                    if (!RANDOM_EVENT_NPCS.contains(n.getId())) continue;
                    reId = n.getId();
                    reName = n.getName() == null ? "" : n.getName();
                    break;
                }
        }
        catch (Throwable ignored) { }
        sb.append("random_event_active=").append(reId >= 0).append("\n");
        sb.append("random_event_id=").append(reId).append("\n");
        sb.append("random_event_npc=").append(sanitiseValue(reName)).append("\n");
        sb.append("random_event_list_source=runelite_randomeventplugin_1.13.3\n");
        return sb.toString();
    }

    private String buildSystemUpdateState() { return systemUpdateBlock; }
    private String buildCombatState()       { return combatBlock; }
    private String buildTimersState()       { return timersBlock; }
    private String buildExtrasState()       { return extrasBlock; }

    // ---- am I in combat? (2.119) -----------------------------------------
    //
    // Josh: "if im in the middle of combat, dont click on a new slayer npc.
    // because some are naturally aggressive and i have auto retaliation on.
    // as it wont let me attack a different one if im in the middle of
    // combat." A click that the game refuses is worse than no click: the
    // module believes it switched target and carries on against an NPC it is
    // not actually fighting.
    //
    // IT HAS TO BE A TIMER, NOT AN INSTANT READ. getInteracting() goes NULL
    // between attacks while a fight is plainly still going on, so a bare
    // "interacting != null" answers "not in combat" several times a fight -
    // which is precisely the moment the module would click something else.
    // The last moment EVIDENCE was seen is stamped, and the age published.
    //
    // Two kinds of evidence, because either one locks the fight:
    //   interacting  - I am engaged with something
    //   attacked_by  - something is engaged with ME (the aggressive case
    //                  Josh named, which auto-retaliate turns into a fight
    //                  without any click of ours)
    //
    // COMBAT_TIMEOUT_MS is 8 game ticks, the usual figure for the combat
    // flag clearing. It is published beside the age and labelled UNMEASURED
    // - a consumer that wants a different margin has the raw age and does
    // not need a new build. Same call as MLM_SETTLE_TICKS.
    static final long COMBAT_TIMEOUT_MS = 4800;

    // Static and package-visible so the checker drives the real rule.
    static boolean combatFromAge(long ageMs)
    {
        if (ageMs < 0) return false;          // never seen: not "in combat"
        return ageMs <= COMBAT_TIMEOUT_MS;
    }

    private String buildCombatBlock(boolean online)
    {
        if (!online)
        {
            // Logged out is NOT "out of combat" in the sense a consumer
            // wants - there is nothing to be in combat with, and acting on
            // a confident false here would be acting while logged out.
            return "player_combat_state=offline\n"
                 + "player_in_combat=false\n"
                 + "player_combat_source=offline\n"
                 + "player_combat_target=\n"
                 + "player_combat_idle_ms=-1\n"
                 + "player_combat_timeout_ms=" + COMBAT_TIMEOUT_MS + "\n";
        }

        Player me = client.getLocalPlayer();
        if (me == null)
        {
            return "player_combat_state=no_player\n"
                 + "player_in_combat=false\n"
                 + "player_combat_source=no_player\n"
                 + "player_combat_target=\n"
                 + "player_combat_idle_ms=-1\n"
                 + "player_combat_timeout_ms=" + COMBAT_TIMEOUT_MS + "\n";
        }

        long now = System.currentTimeMillis();
        String src = "", target = "";

        Actor mine = me.getInteracting();
        if (mine != null)
        {
            src = "interacting";
            target = mine.getName() == null ? "" : mine.getName();
        }
        else
        {
            // Something attacking ME. This is the half that matters for an
            // aggressive slayer task - no click of ours starts it.
            for (NPC n : client.getNpcs())
            {
                if (n == null) continue;
                if (n.getInteracting() != me) continue;
                src = "attacked_by";
                target = n.getName() == null ? "" : n.getName();
                break;
            }
        }

        if (!src.isEmpty())
        {
            combatLastMs = now;
            combatLastTarget = target;
            combatLastSource = src;
        }

        long age = (combatLastMs == 0) ? -1 : (now - combatLastMs);
        boolean inCombat = combatFromAge(age);
        String state = (age < 0) ? "never_seen" : (inCombat ? "in_combat" : "clear");

        return "player_combat_state=" + state + "\n"
             + "player_in_combat=" + inCombat + "\n"
             + "player_combat_source=" + (src.isEmpty() ? (inCombat ? "recent:" + combatLastSource : "none") : src) + "\n"
             + "player_combat_target=" + sanitiseValue(inCombat ? combatLastTarget : "") + "\n"
             + "player_combat_idle_ms=" + age + "\n"
             + "player_combat_timeout_ms=" + COMBAT_TIMEOUT_MS + "\n";
    }

    // ---- the game's own shutdown warning (2.118) --------------------------
    //
    // Before a server update the game writes "System update in: MM:SS" into
    // the private-message chat area, in yellow, counting down to a forced
    // disconnect. Observed live 2026-10-20 at 163.0[0] with text
    // "System update in: 40:35" and colour ffff00.
    //
    // SCANNED, NOT INDEXED. [0] is where it landed that day; it is a PM CHAT
    // LINE, so ordinary traffic moves it. Reading a fixed child index is the
    // go_<label>_0 trap at the Blast Furnace in a different costume - it
    // would quietly read somebody's message instead.
    private static final String SU_PREFIX = "System update in:";

    private String buildSystemUpdateBlock(boolean online)
    {
        if (!online)
        {
            return "system_update_state=offline\n"
                 + "system_update_secs=-1\n"
                 + "system_update_text=\n"
                 + "system_update_source=offline\n";
        }

        net.runelite.api.widgets.Widget c =
                client.getWidget(net.runelite.api.gameval.InterfaceID.PmChat.CONTAINER);
        if (c == null)
        {
            // Not "no update pending" - we could not look. Those need
            // different repairs and read identically as a missing number.
            return "system_update_state=unreadable\n"
                 + "system_update_secs=-1\n"
                 + "system_update_text=\n"
                 + "system_update_source=pmchat_not_loaded\n";
        }

        String[] hit = findSystemUpdateLine(c);
        String found = hit[0];
        String where = hit[1];

        if (found == null)
        {
            // The ordinary state: no update announced. Distinct from
            // unreadable above, and it is the only one of the two that means
            // "carry on".
            return "system_update_state=none\n"
                 + "system_update_secs=-1\n"
                 + "system_update_text=\n"
                 + "system_update_source=no_match\n";
        }

        int secs = parseSystemUpdateSeconds(found);
        return "system_update_state=" + (secs >= 0 ? "counting" : "unparsed") + "\n"
             + "system_update_secs=" + secs + "\n"
             + "system_update_text=" + sanitiseValue(found) + "\n"
             + "system_update_source=" + where + "\n";
    }

    // The scan itself, shared by the published block and by
    // getServerRestartSeconds. ONE source, because two readings of one
    // quantity is how two numbers drift apart in silence - the 2.104
    // reason. Returns {text, where}; text is null when nothing matched.
    private String[] findSystemUpdateLine(net.runelite.api.widgets.Widget c)
    {
        for (int pass = 0; pass < 2; pass++)
        {
            net.runelite.api.widgets.Widget[] kids =
                    (pass == 0) ? c.getDynamicChildren() : c.getChildren();
            if (kids == null) continue;
            for (int i = 0; i < kids.length; i++)
            {
                if (kids[i] == null) continue;
                String t = kids[i].getText();
                if (t == null || t.indexOf(SU_PREFIX) < 0) continue;
                return new String[]{ t, (pass == 0 ? "pmchat_dynamic_" : "pmchat_child_") + i };
            }
        }
        return new String[]{ null, "no_match" };
    }

    // Static and package-visible so the checker drives THIS parser rather
    // than a second copy of it. Returns -1 for anything it cannot read -
    // never 0, which is a real countdown value meaning "now".
    static int parseSystemUpdateSeconds(String text)
    {
        if (text == null) return -1;
        int at = text.indexOf(SU_PREFIX);
        if (at < 0) return -1;
        String rest = text.substring(at + SU_PREFIX.length()).trim();
        int end = 0;
        while (end < rest.length()
               && (Character.isDigit(rest.charAt(end)) || rest.charAt(end) == ':'))
        {
            end++;
        }
        rest = rest.substring(0, end);
        if (rest.isEmpty()) return -1;
        String[] parts = rest.split(":");
        if (parts.length < 2 || parts.length > 3) return -1;
        int total = 0;
        for (String p : parts)
        {
            if (p.isEmpty() || p.length() > 2) return -1;
            try { total = total * 60 + Integer.parseInt(p); }
            catch (NumberFormatException e) { return -1; }
        }
        return total;
    }

    // ---- spellbook ---------------------------------------------------------
    //
    // The NAME is read off the INTERFACE, not off the varbit. The varbit is an
    // index into a cache enum and nobody here has watched all four of its
    // values change, so a hardcoded 0..3 map would be a guess wearing the
    // clothes of a fact. Which spells are PRESENT is a reading. The raw id
    // goes out beside it so the mapping can be measured FROM THE FEED later
    // without a deploy - the same reason ge_offer_price is published raw.
    private String buildSpellbookBlock(boolean online)
    {
        if (!online)
        {
            return "spellbook_state=offline\n"
                 + "spellbook=unknown\n"
                 + "spellbook_id=-1\n"
                 + "spellbook_source=offline\n"
                 + "spellbook_interface_loaded=false\n"
                 + "spellbook_id_map=\n"
                 + "alch_available=false\n"
                 + "alch_point_field=wg_high_alch\n";
        }

        int    id    = -1;
        String idErr = "";
        try { id = client.getVarbitValue(VarbitID.SPELLBOOK); }
        catch (Throwable t) { idErr = t.getClass().getSimpleName(); }

        int     present     = 0;
        String  name        = "unknown";
        boolean alchVisible = false;

        for (int i = 0; i < SB_SIGNATURE.length; i++)
        {
            Widget w = null;
            try { w = client.getWidget(SB_SIGNATURE[i]); } catch (Throwable ignored) { }
            if (w == null) continue;
            present++;
            boolean hidden = true;
            try { hidden = w.isHidden(); } catch (Throwable ignored) { }
            if (hidden) continue;
            name = SB_NAME[i];
            if (SB_SIGNATURE[i] == InterfaceID.MagicSpellbook.HIGH_ALCHEMY) alchVisible = true;
        }

        // THE SIGNATURE ONLY READS WHILE THE TAB IS OPEN, which 2.108 shipped
        // without noticing: with the magic tab shut the spells all still
        // EXIST (interface_loaded=true) and are all hidden, so the name read
        // "unknown" for the 99% of the time nobody is looking at the
        // spellbook. That is not "always on", which is the whole ask.
        //
        // So the pairing is LEARNED instead of assumed. Every time the
        // signature IS readable the id is recorded against the name it was
        // seen with, and a shut tab then reports the remembered name for
        // that id. Nothing is guessed: before the tab has been opened once
        // this session the answer is "unknown", honestly, and the source
        // field always says which of the two answered.
        String source;
        if (!name.equals("unknown"))
        {
            source = "signature";
            if (id >= 0 && id < sbLearned.length) sbLearned[id] = name;
        }
        else if (id >= 0 && id < sbLearned.length && sbLearned[id] != null)
        {
            name   = sbLearned[id];
            source = "remembered_id";
        }
        else if (!idErr.isEmpty())  source = "varbit_error:" + idErr;
        else if (present == 0)      source = "interface_not_loaded";
        else                        source = "tab_closed_and_id_unseen";

        StringBuilder map = new StringBuilder();
        for (int i = 0; i < sbLearned.length; i++)
        {
            if (sbLearned[i] == null) continue;
            if (map.length() > 0) map.append("|");
            map.append(i).append("=").append(sbLearned[i]);
        }

        return "spellbook_state=live\n"
             + "spellbook=" + name + "\n"
             + "spellbook_id=" + id + "\n"
             + "spellbook_source=" + source + "\n"
             + "spellbook_interface_loaded=" + (present > 0) + "\n"
             // What this session has actually WITNESSED, id=name. The map is
             // published rather than kept private so the mapping can be read
             // off the feed and checked against the screen - the same reason
             // ge_offer_price goes out raw beside its source.
             + "spellbook_id_map=" + map + "\n"
             + "alch_available=" + alchVisible + "\n"
             + "alch_point_field=wg_high_alch\n";
    }

    // ---- slayer ------------------------------------------------------------
    private String buildSlayerBlock(boolean online)
    {
        if (!online)
        {
            slLastCount = -1;
            slCountTick = -1;
            slCountTask = "";
            // -1, never 0. slayer_count=0 is a REAL value meaning the task is
            // finished, so a confident zero at the login screen would send a
            // consumer off to buy a new one. Same call as 2.105.
            return "slayer_state=offline\n"
                 + "slayer_task=\nslayer_task_id=-1\nslayer_location=\n"
                 + "slayer_count=-1\nslayer_count_initial=-1\n"
                 + "slayer_points=-1\nslayer_streak=-1\nslayer_master=-1\n"
                 + "slayer_boss_id=-1\n"
                 + "slayer_count_last_change_tick=-1\nslayer_count_still_ticks=-1\n"
                 + "slayer_count_timed_from=offline\n"
                 + "slayer_superiors_unlocked=false\nslayer_superiors_off=false\n"
                 + "slayer_superior_last=\nslayer_superior_ms=0\nslayer_superior_age_ms=-1\n"
                 + "slayer_match_word=\nslayer_npc_filter=\n"
                 + "slayer_seen_names=\nslayer_seen_count=0\nslayer_seen_source=offline\n";
        }

        int count   = client.getVarpValue(VarPlayerID.SLAYER_COUNT);
        int taskId  = client.getVarpValue(VarPlayerID.SLAYER_TARGET);
        int areaId  = client.getVarpValue(VarPlayerID.SLAYER_AREA);
        int initial = client.getVarpValue(VarPlayerID.SLAYER_COUNT_ORIGINAL);
        int points  = client.getVarbitValue(VarbitID.SLAYER_POINTS);
        int master  = client.getVarbitValue(VarbitID.SLAYER_MASTER);
        int bossId  = client.getVarbitValue(VarbitID.SLAYER_TARGET_BOSSID);

        boolean hasTask = count > 0;
        String  task    = hasTask ? slayerTaskName(taskId, bossId) : "";
        String  loc     = (hasTask && areaId > 0) ? slayerAreaName(areaId) : "";

        // THE COUNT NOT MOVING IS THE ANSWER TO "ARE THESE EVEN COUNTING" -
        // the question Josh asked for a location-specific task. It is only
        // readable as the number of ticks SINCE it last moved, so that is what
        // goes out; a consumer compares it with how long it has been killing.
        int tick = -1;
        try { tick = client.getTickCount(); } catch (Throwable ignored) { }
        //
        // AND IT SAYS WHICH KIND OF NUMBER IT IS. A task already assigned
        // when the client started has had no change to time from, so the
        // clock runs from FIRST SIGHT - which reads identically to "109
        // kills have failed to register" and is the opposite conclusion.
        // Same trap as mlm_dep_N_timed_from, caught here by reading the
        // live feed 103 ticks after a restart.
        if (!task.equals(slCountTask))
        {
            slCountTask  = task;
            slLastCount  = count;
            slCountTick  = tick;
            slCountSeen  = false;
        }
        else if (count != slLastCount)
        {
            slLastCount  = count;
            slCountTick  = tick;
            slCountSeen  = true;
        }
        int still = (slCountTick < 0 || tick < 0) ? -1 : (tick - slCountTick);

        String word   = slayerMatchWord(task);
        // 2.116: NAME ONLY. This published "<word>#Attack" from 2.108, which
        // is not a thing the filter parser accepts: parseFilters is an
        // if/else over the token - a leading '#' makes it an ACTION, all
        // digits make it an ID, anything else is a NAME. So "Gargoyle#Attack"
        // was read as the name "gargoyle#attack" and matched nothing, for
        // ever, while looking exactly like a working filter. Mislabel rather
        // than fail loudly, in a field whose whole job is to be pasted
        // somewhere.
        //
        // The Attack test is not lost, only moved: slayer_seen_names already
        // applies it when deciding what is a real target, which is where it
        // can actually be combined with the name.
        String filter = word;

        String seenSource = slayerCollectSeen(task, word);
        StringBuilder seen = new StringBuilder();
        for (String s : slSeen)
        {
            if (seen.length() > 0) seen.append("|");
            seen.append(s);
        }

        long supAge = slSuperiorMs == 0 ? -1 : (System.currentTimeMillis() - slSuperiorMs);

        return "slayer_state=" + (hasTask ? "active" : "no_task") + "\n"
             + "slayer_task=" + task + "\n"
             + "slayer_task_id=" + taskId + "\n"
             + "slayer_location=" + loc + "\n"
             + "slayer_count=" + count + "\n"
             + "slayer_count_initial=" + initial + "\n"
             + "slayer_points=" + points + "\n"
             + "slayer_streak=" + slayerStreak(master) + "\n"
             + "slayer_master=" + master + "\n"
             + "slayer_boss_id=" + bossId + "\n"
             + "slayer_count_last_change_tick=" + slCountTick + "\n"
             + "slayer_count_still_ticks=" + still + "\n"
             + "slayer_count_timed_from=" + (slCountSeen ? "change" : "first_sight") + "\n"
             + "slayer_superiors_unlocked="
                 + (client.getVarbitValue(VarbitID.SLAYER_UNLOCK_SUPERIORMOBS) == 1) + "\n"
             + "slayer_superiors_off="
                 + (client.getVarbitValue(VarbitID.SLAYER_TOGGLEOFF_SUPERIORMOBS) == 1) + "\n"
             + "slayer_superior_last=" + slSuperior + "\n"
             // The ABSOLUTE stamp goes out beside the age, the 2.85 rule:
             // this block is rebuilt every tick so the age is never more
             // than a tick stale, but only the absolute number lets a
             // consumer that polls at its own rate work out its own lateness.
             + "slayer_superior_ms=" + slSuperiorMs + "\n"
             + "slayer_superior_age_ms=" + supAge + "\n"
             + "slayer_match_word=" + word + "\n"
             + "slayer_npc_filter=" + filter + "\n"
             + "slayer_seen_names=" + seen + "\n"
             + "slayer_seen_count=" + slSeen.size() + "\n"
             + "slayer_seen_source=" + seenSource + "\n";
    }

    // The task name out of the game's own cache. Bosses are a sublist: varp
    // 395 reads 98 and the real row sits behind SLAYER_TARGET_BOSSID.
    private String slayerTaskName(int taskId, int bossId)
    {
        try
        {
            int row;
            if (taskId == SL_TASKID_BOSSES)
            {
                java.util.List<Integer> bossRows = client.getDBRowsByValue(
                        DBTableID.SlayerTaskSublist.ID,
                        DBTableID.SlayerTaskSublist.COL_TASK_SUBTABLE_ID, 0, bossId);
                if (bossRows == null || bossRows.isEmpty()) return "";
                Object[] f = client.getDBTableField(
                        bossRows.get(0), DBTableID.SlayerTaskSublist.COL_TASK, 0);
                if (f == null || f.length == 0 || !(f[0] instanceof Integer)) return "";
                row = (Integer) f[0];
            }
            else
            {
                java.util.List<Integer> rows = client.getDBRowsByValue(
                        DBTableID.SlayerTask.ID, DBTableID.SlayerTask.COL_ID, 0, taskId);
                if (rows == null || rows.isEmpty()) return "";
                row = rows.get(0);
            }
            Object[] n = client.getDBTableField(row, DBTableID.SlayerTask.COL_NAME_UPPERCASE, 0);
            if (n == null || n.length == 0 || n[0] == null) return "";
            return sanitiseValue(String.valueOf(n[0]));
        }
        catch (Throwable t) { return ""; }
    }

    private String slayerAreaName(int areaId)
    {
        try
        {
            java.util.List<Integer> rows = client.getDBRowsByValue(
                    DBTableID.SlayerArea.ID, DBTableID.SlayerArea.COL_AREA_ID, 0, areaId);
            if (rows == null || rows.isEmpty()) return "";
            Object[] f = client.getDBTableField(
                    rows.get(0), DBTableID.SlayerArea.COL_AREA_NAME_IN_HELPER, 0);
            if (f == null || f.length == 0 || f[0] == null) return "";
            return sanitiseValue(String.valueOf(f[0]));
        }
        catch (Throwable t) { return ""; }
    }

    // THE STREAK LIVES IN A DIFFERENT PLACE PER MASTER. Reading only
    // SLAYER_TASKS_COMPLETED reports a confident zero on a wilderness or
    // Mortimer streak, which is a wrong number rather than a missing one.
    private int slayerStreak(int master)
    {
        try
        {
            switch (master)
            {
                case 8:  return client.getVarbitValue(VarbitID.SLAYER_WILDERNESS_TASKS_COMPLETED);
                case 10: return client.getVarpValue(VarPlayerID.SLAYER_MORTIMER_TASKS_COMPLETED);
                default: return client.getVarbitValue(VarbitID.SLAYER_TASKS_COMPLETED);
            }
        }
        catch (Throwable t) { return -1; }
    }

    // THE MATCH WORD, NOT A MONSTER TABLE. RuneLite's own Slayer plugin takes
    // the task name, strips the trailing "s" and matches NPC names on a word
    // boundary - "Aberrant spectres" becomes "spectre", which finds Aberrant,
    // Deviant, Abhorrent and Repugnant spectres alike. A hand-kept list of
    // every monster per task would be 130 rows that rot in silence; this
    // cannot name a monster that does not exist or miss one that does.
    //
    // The LAST word is used rather than the whole name, because the family is
    // what the variants share: a superior and a wiki variant keep the noun
    // and change the adjective.
    static String slayerMatchWord(String task)
    {
        if (task == null) return "";
        String t = task.trim();
        if (t.isEmpty()) return "";
        int sp = t.lastIndexOf(' ');
        String w = sp < 0 ? t : t.substring(sp + 1);

        // THE NAIVE STRIP WAS WRONG ON FIVE REAL TASKS, measured against the
        // 152 in RuneLite's own enum: Dwarves -> "Dwarve", Elves -> "Elve",
        // Wolves -> "Wolve", Jellies -> "Jellie", and worst of all
        // "The Cave Kraken Boss" -> "Bos", which is not a word and would
        // word-match something unrelated rather than fail. English has three
        // rules here and they cover every case in that list.
        if (w.length() > 4 && w.endsWith("ies"))
            w = w.substring(0, w.length() - 3) + "y";          // Jellies -> Jelly
        else if (w.length() > 4 && w.endsWith("ves"))
            w = w.substring(0, w.length() - 3) + "f";          // Elves -> Elf
        else if (w.length() > 3 && w.endsWith("s")
                && w.charAt(w.length() - 2) != 's')            // Boss stays Boss
            w = w.substring(0, w.length() - 1);
        return w;
    }

    static boolean slayerNameMatches(String npcName, String word)
    {
        if (npcName == null || word == null || word.isEmpty()) return false;
        String n = npcName.toLowerCase(java.util.Locale.ROOT);
        String w = word.toLowerCase(java.util.Locale.ROOT);
        int at = n.indexOf(w);
        while (at >= 0)
        {
            boolean leftOk = at == 0 || !Character.isLetter(n.charAt(at - 1));
            int end = at + w.length();
            // A trailing "s" belongs to the same word - "spectres" matches
            // "spectre" - but "spectral" must not.
            if (end < n.length() && n.charAt(end) == 's') end++;
            boolean rightOk = end >= n.length() || !Character.isLetter(n.charAt(end));
            if (leftOk && rightOk) return true;
            at = n.indexOf(w, at + 1);
        }
        return false;
    }

    // THE LIST OF WHAT COUNTS BUILDS ITSELF FROM WHAT IS SEEN. This is what
    // the operator orders by priority, and it is an OBSERVATION: a name is in
    // it only because an attackable NPC carrying it stood in the scene. An
    // empty list on a new task is honest - it fills as the variants are met -
    // where a scraped table looks complete on day one and is wrong a year
    // later without ever saying so.
    private String slayerCollectSeen(String task, String word)
    {
        if (!task.equals(slSeenTask))
        {
            slSeenTask = task;
            slSeen.clear();
        }
        if (word.isEmpty()) return "no_task";
        if (slSeen.size() >= SL_SEEN_CAP) return "capped";

        try
        {
            for (NPC n : client.getNpcs())
            {
                if (n == null) continue;
                String nm = n.getName();
                if (nm == null || !slayerNameMatches(nm, word)) continue;
                // The Attack action is what separates a target from scenery
                // wearing the same noun. An action list is a free readiness
                // signal here exactly as it is at the Blast Furnace.
                String[] acts = null;
                try
                {
                    // TRANSFORMED, not raw: an NPC whose form depends on a
                    // varbit carries its real actions only on the transformed
                    // composition, and the raw one can read as unattackable.
                    net.runelite.api.NPCComposition c = n.getTransformedComposition();
                    if (c == null) c = n.getComposition();
                    if (c != null) acts = c.getActions();
                }
                catch (Throwable ignored) { }
                boolean attackable = false;
                if (acts != null)
                    for (String a : acts) if ("Attack".equals(a)) { attackable = true; break; }
                if (!attackable) continue;

                int lvl = -1;
                try { lvl = n.getCombatLevel(); } catch (Throwable ignored) { }
                if (slSeen.size() < SL_SEEN_CAP) slSeen.add(sanitiseValue(nm) + ":" + lvl);
            }
        }
        catch (Throwable t) { return "read_error:" + t.getClass().getSimpleName(); }

        return slSeen.isEmpty() ? "none_in_scene" : "observed";
    }

    // The separators must not be able to appear in a value - the same rule
    // the portfolio rows follow. No OSRS name holds these today; that is not
    // a reason to let one through tomorrow and shift every field after it.
    private static String sanitiseValue(String s)
    {
        if (s == null) return "";
        return s.replaceAll("<[^>]+>", "")
                .replace('|', ' ').replace(':', ' ')
                .replace('\n', ' ').replace('\r', ' ')
                .replace("=", "").trim();
    }

    // =======================================================================
    // 2.108 - /slayer, THE HUMAN VIEW
    //
    // Same reasoning as /widgets, /tick and /motherlode: the numbers are all
    // in /state already, buried in tens of kilobytes, which is not a thing
    // anyone can watch a task count down in. Josh asked "how do i watch the
    // mlm sack count" about exactly this shape of problem in 2.87.
    //
    // RENDERED FROM THE PUBLISHED FIELDS, not recomputed. The two cannot
    // disagree, which is the property 2.104 had to add a self-check to get.
    // =======================================================================
    private void handleSlayerRequest(HttpExchange ex)
    {
        try
        {
            // 2.111: ?fields=1 RETURNS THE KEY=VALUE BLOCK INSTEAD OF THE
            // REPORT. The report above is for a person and uses spaces and
            // arrows as punctuation; parsing it is the exact mistake
            // CLAUDE.md records against the /filter summary line, where an
            // ordinary value contained the separator. /state carries these
            // same fields and is tens of kilobytes, which is why the
            // tracker was reaching for the report in the first place.
            // Same split as /widgets: one door for eyes, one for parsers.
            String q = ex.getRequestURI().getRawQuery();
            if (q != null && q.contains("fields"))
            {
                sendPlain(ex, "plugin_output_version=" + PLUGIN_OUTPUT_VERSION + "\n"
                        + spellbookBlock + slayerBlock);
                return;
            }
            sendPlain(ex, buildSlayerReport());
        }
        catch (Throwable t) { log.warn("GEVisualAid /slayer error: {}", t.getMessage()); }
    }

    private String buildSlayerReport()
    {
        java.util.Map<String, String> f = new java.util.HashMap<>();
        for (String line : (spellbookBlock + slayerBlock).split("\n"))
        {
            int eq = line.indexOf('=');
            if (eq > 0) f.put(line.substring(0, eq), line.substring(eq + 1));
        }

        String nl = System.lineSeparator();
        StringBuilder r = new StringBuilder(1024);
        r.append("SLAYER - task, points and what is in the scene").append(nl);
        r.append("plugin ").append(PLUGIN_OUTPUT_VERSION)
         .append("   read ")
         .append(new java.text.SimpleDateFormat("HH:mm:ss").format(new java.util.Date()))
         .append(nl);
        r.append("---------------------------------------------------------------").append(nl);

        String state = f.getOrDefault("slayer_state", "missing");

        // EVERY WAY OF HAVING NOTHING TO SHOW NAMES WHICH WAY IT IS. Logged
        // out, no task, and a read that threw are three different repairs
        // and an identical blank page.
        if (!state.equals("active") && !state.equals("no_task"))
        {
            r.append("NO READING: ").append(state).append(nl);
            if (state.equals("offline"))
                r.append("  The client is not logged in. Nothing is wrong.").append(nl);
            else if (state.equals("no_reading_yet"))
                r.append("  No game tick has been seen since the plugin started.").append(nl);
            else if (state.startsWith("read_error"))
                r.append("  A client read threw. The cause is in the state above.").append(nl);
            else
                r.append("  Field missing entirely - this plugin is older than 2.108.").append(nl);
            return r.toString();
        }

        if (state.equals("no_task"))
        {
            r.append("NO TASK ASSIGNED").append(nl);
            r.append("  points ").append(f.getOrDefault("slayer_points", "?"))
             .append("   streak ").append(f.getOrDefault("slayer_streak", "?"))
             .append("   master ").append(f.getOrDefault("slayer_master", "?")).append(nl);
            return r.toString();
        }

        String task  = f.getOrDefault("slayer_task", "");
        String left  = f.getOrDefault("slayer_count", "?");
        String init  = f.getOrDefault("slayer_count_initial", "?");
        String loc   = f.getOrDefault("slayer_location", "");

        r.append("TASK   ").append(task.isEmpty() ? "(name unresolved)" : task)
         .append("   ").append(left).append(" left of ").append(init).append(nl);
        r.append("WHERE  ").append(loc.isEmpty() ? "anywhere - no area assigned" : loc).append(nl);
        r.append("POINTS ").append(f.getOrDefault("slayer_points", "?"))
         .append("   streak ").append(f.getOrDefault("slayer_streak", "?")).append(nl);

        String still = f.getOrDefault("slayer_count_still_ticks", "-1");
        String from  = f.getOrDefault("slayer_count_timed_from", "?");
        boolean fromChange = from.equals("change");
        r.append("COUNT   ")
         .append(fromChange ? "last moved " : "watched for ")
         .append(still).append(" ticks");
        try
        {
            // The question Josh actually asked: if these are not counting,
            // they are the wrong monsters or the wrong place. The number is
            // reported raw and the warning is a reading of it, not a rule -
            // a slow kill and a non-counting kill look the same for a while.
            //
            // ONLY ON A REAL CHANGE. Timed from first sight the clock
            // measures how long the client has been up, and warning on that
            // accuses the task of not counting every time you log in.
            if (fromChange && Integer.parseInt(still) > 300)
                r.append("   <-- NOT COUNTING? check the area and the variant");
            else if (!fromChange)
                r.append("   (no kill seen yet this session - not a stall)");
        }
        catch (Exception ignored) { }
        r.append(nl);

        boolean unlocked = "true".equals(f.get("slayer_superiors_unlocked"));
        boolean off      = "true".equals(f.get("slayer_superiors_off"));
        r.append("SUPERIOR ").append(unlocked ? (off ? "unlocked but TOGGLED OFF" : "on")
                                              : "not unlocked");
        String age = f.getOrDefault("slayer_superior_age_ms", "-1");
        if (!age.equals("-1"))
            r.append("   last seen ").append(Long.parseLong(age) / 1000).append("s ago");
        r.append(nl);

        r.append("---------------------------------------------------------------").append(nl);
        r.append("MATCHING  any attackable npc whose name contains \"")
         .append(f.getOrDefault("slayer_match_word", "")).append("\"").append(nl);
        r.append("  npc filter to paste: ")
         .append(f.getOrDefault("slayer_npc_filter", "")).append(nl);
        r.append("  (no monster table - the word comes off the task name, and the")
         .append(nl).append("   Attack action is what separates a target from scenery)")
         .append(nl);

        String src  = f.getOrDefault("slayer_seen_source", "?");
        String seen = f.getOrDefault("slayer_seen_names", "");
        r.append(nl).append("SEEN THIS TASK (").append(f.getOrDefault("slayer_seen_count", "0"))
         .append(", source ").append(src).append(")").append(nl);
        if (seen.isEmpty())
        {
            if (src.equals("none_in_scene"))
                r.append("  Nothing matching is loaded right now. Walk to them.").append(nl);
            else
                r.append("  (").append(src).append(")").append(nl);
        }
        else
        {
            for (String s : seen.split("\\|"))
            {
                int c = s.lastIndexOf(':');
                String nm = c < 0 ? s : s.substring(0, c);
                String lv = c < 0 ? "?" : s.substring(c + 1);
                r.append("  ").append(nm).append("   combat ").append(lv).append(nl);
            }
            r.append(nl).append("  This list is OBSERVED, not a table - a name is here only")
             .append(nl).append("  because one stood in the scene. It fills as you meet them.")
             .append(nl);
        }

        r.append("---------------------------------------------------------------").append(nl);
        r.append("SPELLBOOK ").append(f.getOrDefault("spellbook", "?"))
         .append("  (id ").append(f.getOrDefault("spellbook_id", "?"))
         .append(", from ").append(f.getOrDefault("spellbook_source", "?")).append(")").append(nl);
        r.append("HIGH ALCH ")
         .append("true".equals(f.get("alch_available"))
                 ? "available - randomise inside the wg_high_alch RECT (/widgets)"
                 : "not available (needs the standard book, magic tab open)")
         .append(nl);
        return r.toString();
    }

    // =======================================================================
    // 2.109 - /widgettree, THE WIDGET INSPECTOR AS TEXT
    //
    // CLAUDE.md has said since 2.80 that RuneLite's Widget Inspector is "the
    // only place these ids can be read". It is not - the Inspector has no
    // private data, it walks getWidgetRoots() and reflects over InterfaceID
    // for the names, both of which this plugin can do. What the Inspector
    // has is a window, and a window cannot be grepped, cannot be read on a
    // VM, and has to be transcribed by hand - which is how 2.80 shipped
    // "160:38" against an Inspector printing "160.38" and published nothing
    // for sixteen days.
    //
    // THE SYMBOLIC NAME IS THE POINT. 218.47 is a number that means nothing
    // and rots silently; MagicSpellbook.HIGH_ALCHEMY is the symbol, fails
    // the BUILD on a rename, and is already half the annotation anyone would
    // write by hand. Same reflection RuneLite's own WidgetInspector uses.
    // =======================================================================

    private static final int WT_MAX_DEFAULT = 400;   // runaway stop; says when it bites
    private static final int WT_MAX_CEILING = 4000;
    private static final int WT_DEPTH_MAX   = 12;

    // group<<16|child -> "MagicSpellbook.HIGH_ALCHEMY". Built once, lazily.
    // Not a lookup table in the forbidden sense: it is generated FROM the
    // api jar at runtime, so it cannot disagree with the jar it was built on.
    private volatile java.util.Map<Integer, String> wtNames = null;

    // The canvas transform, captured where buildSceneBlock computes it.
    private volatile boolean wtCanvasOk = false;
    private volatile int     wtOx = 0, wtOy = 0, wtCw = 0, wtCh = 0;
    private volatile double  wtDsx = 1.0, wtDsy = 1.0;

    private volatile String wtQuery    = null;   // set by the HTTP thread
    private volatile String wtResult   = "";     // set by the client thread
    private volatile long   wtResultId = 0;
    private final    Object wtLock     = new Object();

    private java.util.Map<Integer, String> widgetNameMap()
    {
        java.util.Map<Integer, String> m = wtNames;
        if (m != null) return m;
        m = new java.util.HashMap<>();
        try
        {
            for (Class<?> inner : InterfaceID.class.getDeclaredClasses())
            {
                for (java.lang.reflect.Field f : inner.getDeclaredFields())
                {
                    if (f.getType() != int.class) continue;
                    if (!java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                    f.setAccessible(true);
                    m.put(f.getInt(null), inner.getSimpleName() + "." + f.getName());
                }
            }
        }
        catch (Throwable t) { log.warn("GEVisualAid widget name map: {}", t.getMessage()); }
        wtNames = m;
        return m;
    }

    // Applied on the CLIENT THREAD from updateSceneState. The widget tree is
    // client state; walking it from the HTTP thread is the one thing this
    // repo has always refused to do.
    private void applyPendingWidgetTree()
    {
        String q = wtQuery;
        if (q == null) return;
        wtQuery = null;
        String out;
        try { out = buildWidgetTree(q); }
        catch (Throwable t)
        { out = "widgettree_state=read_error:" + t.getClass().getSimpleName() + "\n"; }
        synchronized (wtLock)
        {
            wtResult = out;
            wtResultId++;
            wtLock.notifyAll();
        }
    }

    private void handleWidgetTreeRequest(HttpExchange ex)
    {
        try
        {
            String q = ex.getRequestURI().getRawQuery();
            if (q == null) q = "";

            // Logged out there is no interface tree to walk, and no GameTick
            // to walk it on - so a request would wait the full timeout and
            // then report a timeout, which reads as a broken endpoint rather
            // than as a client at the login screen. Answer here instead.
            if (client.getGameState() != GameState.LOGGED_IN)
            {
                sendPlain(ex, "plugin_output_version=" + PLUGIN_OUTPUT_VERSION + "\n"
                        + "widgettree_state=offline\n"
                        + "No interface tree exists while logged out. Log in and ask again.\n");
                return;
            }

            long before = wtResultId;
            wtQuery = q;
            synchronized (wtLock)
            {
                long deadline = System.currentTimeMillis() + 2500;
                while (wtResultId == before)
                {
                    long left = deadline - System.currentTimeMillis();
                    if (left <= 0) break;
                    wtLock.wait(left);
                }
            }
            if (wtResultId == before)
            {
                sendPlain(ex, "plugin_output_version=" + PLUGIN_OUTPUT_VERSION + "\n"
                        + "widgettree_state=timeout\n"
                        + "The client thread did not answer within 2.5s. Ticks may have\n"
                        + "stopped (loading, lag, or the client lost focus mid-login).\n");
                return;
            }
            sendPlain(ex, wtResult);
        }
        catch (Throwable t) { log.warn("GEVisualAid /widgettree error: {}", t.getMessage()); }
    }

    private String buildWidgetTree(String query)
    {
        java.util.Map<String, String> p = new java.util.HashMap<>();
        for (String kv : query.split("&"))
        {
            if (kv.isEmpty()) continue;
            int eq = kv.indexOf('=');
            String k = eq < 0 ? kv : kv.substring(0, eq);
            String v = eq < 0 ? ""  : kv.substring(eq + 1);
            try { v = java.net.URLDecoder.decode(v, "UTF-8"); } catch (Throwable ignored) { }
            p.put(k.toLowerCase(java.util.Locale.ROOT), v);
        }

        int     group   = intOr(p.get("group"), -1);
        String  find    = p.getOrDefault("find", "").trim().toLowerCase(java.util.Locale.ROOT);
        boolean visOnly = "1".equals(p.get("visible")) || "true".equals(p.get("visible"));
        boolean all     = "1".equals(p.get("all"))     || "true".equals(p.get("all"));
        int     max     = Math.min(WT_MAX_CEILING, Math.max(1, intOr(p.get("max"), WT_MAX_DEFAULT)));

        String nl = System.lineSeparator();
        StringBuilder r = new StringBuilder(8192);
        r.append("WIDGET TREE - the Widget Inspector, as text").append(nl);
        r.append("plugin ").append(PLUGIN_OUTPUT_VERSION)
         .append("   read ")
         .append(new java.text.SimpleDateFormat("HH:mm:ss").format(new java.util.Date()))
         .append(nl);
        r.append("filters: group=").append(group < 0 ? "any" : group)
         .append("  find=").append(find.isEmpty() ? "-" : find)
         .append("  visible_only=").append(visOnly)
         .append("  max=").append(max).append(nl);
        r.append("usage: /widgettree?group=218  ?find=alch  ?visible=1  ?max=800  ?all=1")
         .append(nl);
        r.append("save : add the matches to a widget box, merged, keeping what is")
         .append(nl)
         .append("       already there:  &save=global  or  &save=set1 .. set10")
         .append(nl)
         .append("       &replace=1 overwrites instead. The LABEL is the annotation -")
         .append(nl)
         .append("       rename it in the settings box to say what it is.")
         .append(nl);
        r.append("-----------------------------------------------------------------")
         .append(nl);

        // An unfiltered walk is tens of thousands of rows. Refuse rather than
        // truncate: a truncated dump looks like a complete one that is simply
        // missing what you were after, which is the worst of both.
        if (group < 0 && find.isEmpty() && !all)
        {
            r.append("REFUSED: no filter given.").append(nl);
            r.append("The whole tree is tens of thousands of rows and a truncated dump")
             .append(nl)
             .append("reads exactly like a complete one missing what you wanted.")
             .append(nl)
             .append("Narrow it with ?group= or ?find=, or say ?all=1 to mean it.")
             .append(nl);
            return r.toString();
        }

        java.util.Map<Integer, String> names = widgetNameMap();
        int[] counters = new int[]{ 0, 0 };   // [0] emitted, [1] visited
        // Collected during the SAME walk that prints them, so what gets
        // saved is exactly what you just looked at - not a second walk that
        // could match differently.
        java.util.List<String[]> found = new java.util.ArrayList<>();

        Widget[] roots;
        try { roots = client.getWidgetRoots(); }
        catch (Throwable t)
        {
            r.append("REFUSED: getWidgetRoots() threw ").append(t.getClass().getSimpleName()).append(nl);
            return r.toString();
        }
        if (roots == null) roots = new Widget[0];

        StringBuilder body = new StringBuilder(8192);
        for (Widget w : roots)
            wtWalk(w, 0, group, find, visOnly, max, names, counters, body, found);

        r.append(body);
        r.append("-----------------------------------------------------------------")
         .append(nl);
        r.append("visited ").append(counters[1]).append("   printed ").append(counters[0]).append(nl);
        // THE CAP SAYS WHEN IT BITES. 2.81's widget cap was 24, was blown by
        // the first real list of 50, and kept the first 24 in silence while
        // the rest read as "not found" - the wrong diagnosis entirely.
        if (counters[0] >= max)
            r.append("*** CAP HIT at ").append(max)
             .append(" - there are MORE. Narrow the filter or raise ?max=").append(nl);
        if (counters[0] == 0)
            r.append("Nothing matched. An interface that is not open has no widgets at")
             .append(nl)
             .append("all, so an empty result here is usually a closed tab, not a bad id.")
             .append(nl);

        // 2.110: save what was just listed. AFTER the listing, deliberately -
        // you see exactly what is about to be written, in the same response,
        // before it is written.
        String save = p.getOrDefault("save", "").trim();
        if (!save.isEmpty())
        {
            boolean replace = "1".equals(p.get("replace")) || "true".equals(p.get("replace"));
            r.append(nl);
            r.append(widgetTreeSave(save, replace, found));
        }
        return r.toString();
    }

    private void wtWalk(Widget w, int depth, int group, String find, boolean visOnly,
                        int max, java.util.Map<Integer, String> names,
                        int[] counters, StringBuilder out, java.util.List<String[]> found)
    {
        if (w == null || depth > WT_DEPTH_MAX || counters[0] >= max) return;
        counters[1]++;

        int id = -1, g = -1, c = -1;
        try { id = w.getId(); g = id >>> 16; c = id & 0xFFFF; } catch (Throwable ignored) { }

        boolean hidden = true;
        try { hidden = w.isHidden(); } catch (Throwable ignored) { }

        String name = names.get(id);
        String text = "";
        try { text = w.getText() == null ? "" : w.getText().replaceAll("<[^>]+>", "").trim(); }
        catch (Throwable ignored) { }

        boolean groupOk = group < 0 || g == group;
        boolean findOk  = find.isEmpty()
                || (name != null && name.toLowerCase(java.util.Locale.ROOT).contains(find))
                || text.toLowerCase(java.util.Locale.ROOT).contains(find)
                || (g + "." + c).contains(find);
        boolean visOk   = !visOnly || !hidden;

        if (groupOk && findOk && visOk && id >= 0)
        {
            java.awt.Rectangle b = null;
            try { b = w.getBounds(); } catch (Throwable ignored) { }
            int sprite = -1, itemId = -1, type = -1;
            try { sprite = w.getSpriteId(); } catch (Throwable ignored) { }
            try { itemId = w.getItemId();   } catch (Throwable ignored) { }
            try { type   = w.getType();     } catch (Throwable ignored) { }

            StringBuilder acts = new StringBuilder();
            try
            {
                String[] a = w.getActions();
                if (a != null)
                    for (String s : a)
                        if (s != null && !s.isEmpty())
                        { if (acts.length() > 0) acts.append("/"); acts.append(s); }
            }
            catch (Throwable ignored) { }

            for (int i = 0; i < depth && i < 8; i++) out.append("  ");
            out.append(g).append('.').append(c);
            if (name != null) out.append("  ").append(name);
            out.append("  type=").append(type);
            out.append(hidden ? "  HIDDEN" : "  visible");
            // THE RECT, ALWAYS - never a bare centre. RULE ZERO: a clickable
            // thing is four numbers, and this page is read by someone
            // deciding what to click.
            //
            // IN DESKTOP PIXELS, THE SAME SPACE /widgets USES. The raw bounds
            // are canvas-relative and roughly 1/1.32 of the real thing here;
            // printed under the same word "rect" they are a trap, because 62,5
            // is a perfectly plausible-looking coordinate that clicks the
            // corner of the screen. The canvas figure is kept beside it under
            // its own name.
            if (b != null && b.width > 0 && b.height > 0)
            {
                // A HIDDEN WIDGET'S BOUNDS ARE NOT WHERE IT WILL BE SHOWN.
                // Measured 2026-10-19: high alch read 3370,1837 with the tab
                // open and 91,42 with it shut - the shut figure is a position
                // inside the spellbook panel's own layout, never laid out
                // against the canvas. Printing it as "rect" puts a
                // plausible, wrong click point beside the word HIDDEN, which
                // is the canvas-vs-desktop trap one step further in.
                // /widgets already answers -1 for exactly this; match it, and
                // keep the SIZE, which is the part that stays useful.
                if (hidden)
                {
                    out.append("  rect=hidden")
                       .append("  size=").append((int) (b.width * (wtCanvasOk ? wtDsx : 1)))
                       .append('x').append((int) (b.height * (wtCanvasOk ? wtDsy : 1)));
                }
                else if (wtCanvasOk)
                {
                    out.append("  rect=")
                       .append(toScreenX(b.x, wtOx, wtDsx)).append(',')
                       .append(toScreenY(b.y, wtOy, wtDsy)).append(',')
                       .append(toScreenX(b.x + b.width,  wtOx, wtDsx)).append(',')
                       .append(toScreenY(b.y + b.height, wtOy, wtDsy))
                       .append("  (").append((int) (b.width * wtDsx))
                       .append('x').append((int) (b.height * wtDsy)).append(')');
                }
                else
                {
                    // Never print raw bounds as "rect". Canvas tracking off,
                    // or the canvas not on screen yet: say which.
                    out.append("  rect=no_transform(canvas_off)");
                }
                out.append("  canvas=").append(b.x).append(',').append(b.y)
                   .append(',').append(b.x + b.width).append(',').append(b.y + b.height);
                // A SCROLLED-OUT WIDGET STILL HAS A RECTANGLE, just somewhere
                // else - possibly over the game world, where clicking it walks
                // the player. 2.66 learned this on bank items. Name it here.
                if (wtCanvasOk && (b.x + b.width < 0 || b.y + b.height < 0
                        || (wtCw > 0 && b.x > wtCw) || (wtCh > 0 && b.y > wtCh)))
                    out.append("  OFFSCREEN-DO-NOT-CLICK");
            }
            else
                out.append("  rect=none");
            if (sprite >= 0) out.append("  sprite=").append(sprite);
            if (itemId > 0)  out.append("  item=").append(itemId);
            if (acts.length() > 0) out.append("  actions=[").append(acts).append(']');
            if (!text.isEmpty())
                out.append("  text=\"")
                   .append(text.length() > 60 ? text.substring(0, 60) + "..." : text)
                   .append('"');
            out.append(System.lineSeparator());
            counters[0]++;
            if (found != null)
                found.add(new String[]{ widgetSaveLabel(name, g, c, -1), g + "." + c });
        }

        try { wtWalkAll(w.getStaticChildren(),  depth + 1, group, find, visOnly, max, names, counters, out, found); }
        catch (Throwable ignored) { }
        try { wtWalkAll(w.getDynamicChildren(), depth + 1, group, find, visOnly, max, names, counters, out, found); }
        catch (Throwable ignored) { }
        try { wtWalkAll(w.getNestedChildren(),  depth + 1, group, find, visOnly, max, names, counters, out, found); }
        catch (Throwable ignored) { }
    }

    private void wtWalkAll(Widget[] kids, int depth, int group, String find, boolean visOnly,
                           int max, java.util.Map<Integer, String> names,
                           int[] counters, StringBuilder out, java.util.List<String[]> found)
    {
        if (kids == null) return;
        for (Widget k : kids) wtWalk(k, depth, group, find, visOnly, max, names, counters, out, found);
    }

    private static int intOr(String s, int dflt)
    {
        if (s == null || s.isEmpty()) return dflt;
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return dflt; }
    }

    // =======================================================================
    // 2.110 - ALCH VALUES, AND THE RULE THAT USES THEM
    //
    // Josh's rule, 2026-10-18: "only alch unless the ge is 30% above...
    // holding 1 rune square shield isnt as good as high alching 3." So alch
    // is the DEFAULT and a high GE price is the exception, which is the
    // right way round for slayer and the wrong way round for flipping - the
    // threshold is published so it is obvious which is in force.
    //
    // BOTH NUMBERS COME FROM THE CLIENT, NOT A TABLE. getHaPrice() is the
    // game's own alch value and itemManager.getItemPrice() is RuneLite's
    // live price. An alch-value table would be ~30,000 rows that rot.
    //
    // THE VERDICT IS PUBLISHED WITH ITS TERMS BESIDE IT, the 2.104 rule: a
    // consumer can check alch_verdict against ha_price, ge_price and
    // alch_margin_pct and see the arithmetic, instead of trusting a word.
    // =======================================================================

    private static final int ITEM_LOOKUP_CAP = 60;   // runaway stop; says when it bites

    // ALCH WHEN THE GE PRICE DOES NOT BEAT THE ALCH VALUE BY THE MARGIN.
    // Static and package-visible so mlmCheck calls the real one rather than
    // a copy - the 2.105 reason.
    //
    // -1 in means unknown, and unknown is never a verdict: an item whose
    // price could not be read must not be alched on the strength of a
    // missing number. That is the -1-versus-0 rule applied to a decision
    // rather than to a field.
    static String alchVerdict(long haPrice, long gePrice, boolean geTradeable, int marginPct)
    {
        if (haPrice <= 0)        return "no_alch_value";
        if (!geTradeable)        return "alch";          // cannot be sold, so the GE side cannot win
        if (gePrice < 0)         return "unknown_ge_price";
        long threshold = haPrice + (haPrice * marginPct) / 100L;
        return gePrice > threshold ? "keep" : "alch";
    }

    private long safeHaPrice(int id)
    {
        try { return itemManager.getItemComposition(id).getHaPrice(); }
        catch (Throwable t) { return -1; }
    }

    private boolean safeGeTradeable(int id)
    {
        try { return itemManager.getItemComposition(id).isGeTradeable(); }
        catch (Throwable t) { return false; }
    }

    private long safeGePrice(int id)
    {
        try { return itemManager.getItemPrice(id); }
        catch (Throwable t) { return -1; }
    }

    private int alchMarginPct()
    {
        try { return Math.max(0, config.alchMarginPercent()); }
        catch (Throwable t) { return 30; }
    }

    // ---- /item?ids=1113,1127 ----------------------------------------------
    //
    // THE DROP-LIST UI NEEDS VALUES FOR ITEMS THE PLAYER DOES NOT OWN, which
    // per-inventory-slot fields can never answer. Lookup by ID, not by name:
    // a name lookup means scanning ~30,000 compositions on the client thread
    // the first time anyone asks, and the suite already resolves names to
    // ids through the wiki mapping it fetches for the tracker.
    private void handleItemRequest(HttpExchange ex)
    {
        try
        {
            String q = ex.getRequestURI().getRawQuery();
            if (q == null) q = "";
            String ids = "";
            for (String kv : q.split("&"))
            {
                int eq = kv.indexOf('=');
                if (eq > 0 && kv.substring(0, eq).equalsIgnoreCase("ids"))
                {
                    ids = kv.substring(eq + 1);
                    try { ids = java.net.URLDecoder.decode(ids, "UTF-8"); } catch (Throwable ignored) { }
                }
            }

            StringBuilder r = new StringBuilder(2048);
            r.append("plugin_output_version=").append(PLUGIN_OUTPUT_VERSION).append("\n");
            r.append("alch_margin_pct=").append(alchMarginPct()).append("\n");
            r.append("# keep when ge_price > ha_price * (1 + margin/100), else alch\n");
            r.append("# ids=<comma separated item ids>. Names are not accepted: resolve\n");
            r.append("# them through the wiki mapping, as the tracker already does.\n");

            if (ids.trim().isEmpty())
            {
                r.append("item_state=no_ids\n");
                sendPlain(ex, r.toString());
                return;
            }

            // ON THE CLIENT THREAD, and WAITED FOR. The rows below read
            // ItemComposition, which is client state; off-thread it quietly
            // yields nothing rather than throwing.
            final String idsFinal = ids;
            final StringBuilder rows = new StringBuilder(2048);
            final java.util.concurrent.CountDownLatch done =
                    new java.util.concurrent.CountDownLatch(1);
            clientThread.invoke(() -> {
                try { buildItemRows(idsFinal, rows); }
                catch (Throwable t) { rows.append("item_state=read_error:")
                        .append(t.getClass().getSimpleName()).append("\n"); }
                finally { done.countDown(); }
            });
            if (!done.await(3, java.util.concurrent.TimeUnit.SECONDS))
            {
                r.append("item_state=timeout\n");
                r.append("# the client thread did not answer in 3s\n");
                sendPlain(ex, r.toString());
                return;
            }
            r.append(rows);
            sendPlain(ex, r.toString());
        }
        catch (Throwable t) { log.warn("GEVisualAid /item error: {}", t.getMessage()); }
    }

    private void buildItemRows(String ids, StringBuilder r)
    {
        {
            int margin = alchMarginPct();
            int n = 0, skipped = 0;
            for (String tok : ids.split("[,;\\s]+"))
            {
                if (tok.isEmpty()) continue;
                if (n >= ITEM_LOOKUP_CAP) { skipped++; continue; }
                int id;
                try { id = Integer.parseInt(tok.trim()); }
                catch (Exception e)
                {
                    r.append("item_").append(n).append("_id=-1\n");
                    r.append("item_").append(n).append("_state=not_a_number:").append(tok).append("\n");
                    n++;
                    continue;
                }

                String name = "";
                try { name = itemManager.getItemComposition(id).getName(); }
                catch (Throwable ignored) { }

                // AN UNKNOWN ID RETURNS A STUB NAMED "null" - the four-letter
                // STRING, not a Java null - so an isEmpty() test never fires
                // and id 99999999 published name=null, state=ok and two
                // zeroes. A consumer puts that in a drop list as a real item
                // worth nothing. Observed live before this line existed.
                boolean real = !(name == null || name.isEmpty() || name.equals("null"));
                if (!real)
                {
                    r.append("item_").append(n).append("_id=").append(id).append("\n");
                    r.append("item_").append(n).append("_name=\n");
                    // -1 and not 0: 0 is a real alch value (coins have one)
                    // and would read as "known, and worthless".
                    r.append("item_").append(n).append("_ha_price=-1\n");
                    r.append("item_").append(n).append("_ge_price=-1\n");
                    r.append("item_").append(n).append("_ge_tradeable=false\n");
                    // THE SAME FIELDS AS THE REAL BRANCH. A field that
                    // appears only when the item exists reads downstream as
                    // "this plugin is too old" rather than "no such item",
                    // and sends the repair to the wrong machine. stackable
                    // is false rather than absent; noted_id is -1, the
                    // unknown marker, not 0 which is a real id.
                    r.append("item_").append(n).append("_stackable=false\n");
                    r.append("item_").append(n).append("_noted_id=-1\n");
                    r.append("item_").append(n).append("_alch=unknown_item\n");
                    r.append("item_").append(n).append("_state=no_such_item\n");
                    n++;
                    continue;
                }

                long ha = safeHaPrice(id);
                long ge = safeGePrice(id);
                boolean tr = safeGeTradeable(id);

                r.append("item_").append(n).append("_id=").append(id).append("\n");
                r.append("item_").append(n).append("_name=").append(sanitiseValue(name)).append("\n");
                r.append("item_").append(n).append("_ha_price=").append(ha).append("\n");
                r.append("item_").append(n).append("_ge_price=").append(ge).append("\n");
                r.append("item_").append(n).append("_ge_tradeable=").append(tr).append("\n");
                // 2.112: WHETHER A PICK-UP NEEDS A FREE SLOT. Josh,
                // 2026-10-19, on noted drops: "if we have some in our
                // inventory we can continue to pick them up even if the
                // inventory is full. Where as non noted items, need a
                // spare slot."
                //
                // The wiki marks the NOTED drops, but that is only half of
                // it: coins, runes and arrows stack natively and behave the
                // same way, and no wiki column says so. isStackable() is the
                // game's own answer. getLinkedNoteId() gives the noted form
                // where one exists, which is what an inventory check has to
                // match against - the note and the item are different ids.
                boolean stk = false;
                int noteId = -1;
                try
                {
                    ItemComposition c = itemManager.getItemComposition(id);
                    stk    = c.isStackable();
                    noteId = c.getLinkedNoteId();
                }
                catch (Throwable ignored) { }
                r.append("item_").append(n).append("_stackable=").append(stk).append("\n");
                r.append("item_").append(n).append("_noted_id=").append(noteId).append("\n");
                r.append("item_").append(n).append("_alch=")
                 .append(alchVerdict(ha, ge, tr, margin)).append("\n");
                r.append("item_").append(n).append("_state=ok\n");
                n++;
            }
            r.append("item_count=").append(n).append("\n");
            // THE CAP SAYS WHEN IT BITES, like every other cap here.
            if (skipped > 0)
                r.append("item_skipped=").append(skipped)
                 .append("\nitem_state=capped_at_").append(ITEM_LOOKUP_CAP).append("\n");
        }
    }

    // =======================================================================
    // 2.110 - /widgettree?save= : CAPTURE WHAT YOU JUST FOUND
    //
    // Josh: "I could highlight all of the spellbook spells if i wanted and
    // just save them so you can see. Then maybe let me annotate next to them
    // what they are."
    //
    // THE LABEL IS THE ANNOTATION. There is no separate notes field, on
    // purpose: the symbolic name already says what a widget is
    // (MagicSpellbook.HIGH_ALCHEMY -> MagicSpellbook_HIGH_ALCHEMY), and
    // renaming the left-hand side in the settings box is the annotation. A
    // parallel notes store would be a second place to keep the same fact,
    // and the two would disagree the first time one was edited.
    //
    // IT MERGES, IT DOES NOT CLOBBER. Overwriting the widget box destroys
    // whatever another activity had configured and persists that to the
    // RuneLite profile - the hazard CLAUDE.md records for /filter?scenery=.
    // Existing labels are kept and only genuinely new ones are added, unless
    // replace=1 is passed, which has to be meant.
    // =======================================================================

    private static final int WT_SAVE_CAP = 120;   // just under the 128 widget cap

    // Returns a report, or "" when no save was asked for.
    private String widgetTreeSave(String target, boolean replace,
                                  java.util.List<String[]> found)
    {
        String nl = System.lineSeparator();
        StringBuilder r = new StringBuilder(512);

        // Which config key. Same set<N><field> pattern /filter already uses
        // (2.78), so there is no second spelling of something
        // GEVisualAidConfig spells once.
        String key;
        if (target.equalsIgnoreCase("global") || target.equalsIgnoreCase("widgets"))
            key = "widgetList";
        else if (target.toLowerCase(java.util.Locale.ROOT).matches("set([1-9]|10)"))
            key = "set" + target.substring(3) + "Widgets";
        else
        {
            r.append("SAVE REFUSED: unknown target \"").append(target).append("\"").append(nl);
            r.append("  use save=global, or save=set1 .. save=set10").append(nl);
            return r.toString();
        }

        String existing = "";
        try
        {
            String cur = configManager.getConfiguration("ge-visual-aid", key);
            if (cur != null) existing = cur;
        }
        catch (Throwable ignored) { }

        java.util.LinkedHashMap<String, String> merged = new java.util.LinkedHashMap<>();
        if (!replace)
        {
            for (String tok : existing.split("[,;\r\n]+"))
            {
                tok = tok.trim();
                if (tok.isEmpty()) continue;
                int eq = tok.indexOf('=');
                if (eq > 0) merged.put(tok.substring(0, eq).trim(), tok.substring(eq + 1).trim());
            }
        }
        int before = merged.size();

        int added = 0, already = 0, collided = 0, overCap = 0;
        StringBuilder collisions = new StringBuilder();
        for (String[] f : found)
        {
            String label = f[0], id = f[1];
            if (merged.size() >= WT_SAVE_CAP) { overCap++; continue; }
            String prev = merged.get(label);
            if (prev == null)              { merged.put(label, id); added++; }
            else if (prev.equals(id))      { already++; }
            else
            {
                // A DUPLICATE LABEL IS SILENTLY DROPPED BY parseWidgets, so a
                // collision written here would match nothing for ever while
                // looking configured. Name it and keep what was there.
                collided++;
                if (collisions.length() > 0) collisions.append(", ");
                collisions.append(label).append(" (have ").append(prev)
                          .append(", found ").append(id).append(")");
            }
        }

        StringBuilder spec = new StringBuilder();
        for (java.util.Map.Entry<String, String> e : merged.entrySet())
        {
            if (spec.length() > 0) spec.append(",");
            spec.append(e.getKey()).append("=").append(e.getValue());
        }

        synchronized (pendingConfig) { pendingConfig.add(new String[]{ key, spec.toString() }); }

        r.append("SAVED to ").append(key).append(replace ? "  (REPLACED)" : "  (merged)").append(nl);
        r.append("  was ").append(before).append(" entries, now ").append(merged.size()).append(nl);
        r.append("  added ").append(added)
         .append(", already present ").append(already)
         .append(", collisions ").append(collided).append(nl);
        if (collided > 0)
        {
            r.append("  COLLIDED (kept what was there - a duplicate label matches").append(nl);
            r.append("  nothing for ever while looking configured):").append(nl);
            r.append("    ").append(collisions).append(nl);
        }
        if (overCap > 0)
            r.append("  *** ").append(overCap).append(" NOT SAVED - cap ")
             .append(WT_SAVE_CAP).append(" reached. Narrow the filter.").append(nl);
        r.append("  the write is queued and applies on the next game tick;").append(nl);
        r.append("  rename any label in the settings box - the label IS the note.").append(nl);
        return r.toString();
    }

    // group.child[.index] -> a label. The symbolic name when the api has one,
    // because that is already the annotation anyone would write by hand.
    static String widgetSaveLabel(String symbolicName, int g, int c, int idx)
    {
        String base;
        if (symbolicName != null && !symbolicName.isEmpty())
            base = symbolicName.replace('.', '_');
        else
            base = "w" + g + "_" + c;
        if (idx >= 0) base = base + "_" + idx;
        // Its own sanitiser rather than sanitiseKey, which is an instance
        // method: this one has to be static so mlmCheck calls the real thing
        // instead of a copy. The input is already a symbol, so the rule is
        // only "keep what a label may contain".
        StringBuilder out = new StringBuilder(base.length());
        for (int i = 0; i < base.length(); i++)
        {
            char ch = base.charAt(i);
            boolean ok = (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')
                      || (ch >= '0' && ch <= '9') || ch == '_';
            out.append(ok ? ch : '_');
        }
        return out.toString();
    }
}
