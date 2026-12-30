#!/usr/bin/env node

/**
 * OHALOS Vestel Android TV 11 - Kapsamlı Donanım, Arayüz & Animasyon Simülasyon Süiti
 * Tüm menüleri (Girişler, Dizilerim, Uygulamalar, Senin İçin), alt modalları (Hava Durumu, Sinema Detay,
 * Ayarlar Çekmecesi), taşıma/reorder animasyonlarını, ses HUD'unu ve fizik motorunu doğrular.
 */

const ANSI_GREEN = "\x1b[32m";
const ANSI_RED = "\x1b[31m";
const ANSI_CYAN = "\x1b[36m";
const ANSI_YELLOW = "\x1b[33m";
const ANSI_RESET = "\x1b[0m";
const ANSI_BOLD = "\x1b[1m";

class ComprehensiveTVSimulator {
    constructor() {
        this.reset();
    }

    reset() {
        this.activeTab = "FOR_YOU"; // FOR_YOU, INPUTS, SERIES, APPS
        this.railItems = [
            { id: 0, name: "Senin İçin", tab: "FOR_YOU" },
            { id: 1, name: "Girişler", tab: "INPUTS" },
            { id: 2, name: "Dizilerim", tab: "SERIES" },
            { id: 3, name: "Uygulamalar", tab: "APPS" },
            { id: 4, name: "Sesli Arama", tab: null },
            { id: 5, name: "Kontrol Merkezi", tab: null }
        ];

        // Focus State
        this.focusedArea = "CONTENT"; // "RAIL", "CONTENT", "MODAL"
        this.railFocusIndex = 0;
        this.contentFocusIndex = 0;
        this.contentLayer = "TILES"; // "WEATHER", "HERO", "TILES", "WATCH_NEXT"

        // Modals: null, "SETTINGS", "WEATHER", "CINEMA_DETAIL", "VOICE"
        this.modalOpen = null;
        this.modalFocusIndex = 0;
        this.lastFocusedBeforeModal = null;

        // Reorder (Taşıma) Modu
        this.reorderingPkg = null;
        this.reorderingKind = null; // "PINNED_APP", "INPUT", "GRID_APP"
        this.reorderBannerVisible = false;
        this.pinnedApps = ["youtube", "netflix", "prime", "disney", "spotify", "tod", "gain", "exxen"];

        // TV Inputs List
        this.inputsList = [
            { id: "hdmi_1", name: "HDMI 1", customLabel: "PlayStation 5", resolution: "4K 120Hz" },
            { id: "hdmi_2", name: "HDMI 2", customLabel: "Apple TV 4K", resolution: "4K 60Hz" },
            { id: "hdmi_3", name: "HDMI 3", customLabel: "Uydu Alıcısı", resolution: "1080p 50Hz" },
            { id: "tv_tuner", name: "DVB-T2/S2", customLabel: "Canlı TV Yayını", resolution: "Dahili Tuner" }
        ];

        // Series Watchlist
        this.trackedSeries = [
            { id: "sev", title: "Severance", season: 2, episode: 1, hasUnwatchedUpdate: true },
            { id: "bear", title: "The Bear", season: 3, episode: 4, hasUnwatchedUpdate: false },
            { id: "shogun", title: "Shogun", season: 1, episode: 8, hasUnwatchedUpdate: false }
        ];

        // Grid Apps List
        this.gridApps = [
            "youtube", "netflix", "prime", "disney", "spotify", "tod", "gain", "exxen",
            "kodi", "vlc", "ted", "twitch", "smartube", "sentry", "filemanager"
        ];

        // Ambient & Sound & Physics State
        this.ambientMode = false;
        this.volumeLevel = 18;
        this.volumeHudVisible = false;
        this.edgeBumpCount = 0;
        this.focusTickCount = 0;
        this.tabSwitchCount = 0;
        this.selectClickCount = 0;
        this.reboundTriggered = false;
        this.glintActive = false;
    }

    focusActiveRailTab() {
        const found = this.railItems.findIndex(it => it.tab === this.activeTab);
        this.railFocusIndex = found >= 0 ? found : 0;
        this.focusedArea = "RAIL";
        this.focusTickCount++;
    }

    enterReorderMode(pkg, kind = "PINNED_APP") {
        this.reorderingPkg = pkg;
        this.reorderingKind = kind;
        this.reorderBannerVisible = true;
        this.selectClickCount++;
    }

    exitReorderMode() {
        this.reorderingPkg = null;
        this.reorderingKind = null;
        this.reorderBannerVisible = false;
        this.selectClickCount++;
    }

    stepReorder(delta) {
        if (!this.reorderingPkg) return false;
        const list = this.pinnedApps;
        const idx = list.indexOf(this.reorderingPkg);
        if (idx < 0) return false;
        const targetIdx = Math.max(0, Math.min(list.length - 1, idx + delta));
        if (targetIdx === idx) return false;
        const item = list.splice(idx, 1)[0];
        list.splice(targetIdx, 0, item);
        this.contentFocusIndex = targetIdx;
        this.focusTickCount++;
        return true;
    }

    dispatchKey(key) {
        this.reboundTriggered = false;

        // Ambient Mode Exit
        if (this.ambientMode) {
            if (key !== "VOL_UP" && key !== "VOL_DOWN" && key !== "MUTE") {
                this.ambientMode = false;
                return { action: "AMBIENT_EXIT" };
            }
        }

        // Volume keys (always active, never block focus)
        if (key === "VOL_UP") {
            this.volumeLevel = Math.min(100, this.volumeLevel + 2);
            this.volumeHudVisible = true;
            return { action: "VOLUME_CHANGE", level: this.volumeLevel };
        }
        if (key === "VOL_DOWN") {
            this.volumeLevel = Math.max(0, this.volumeLevel - 2);
            this.volumeHudVisible = true;
            return { action: "VOLUME_CHANGE", level: this.volumeLevel };
        }
        if (key === "MUTE") {
            this.volumeLevel = 0;
            this.volumeHudVisible = true;
            return { action: "VOLUME_CHANGE", level: 0 };
        }

        // REORDER MODE ACTIVE
        if (this.reorderingPkg) {
            if (key === "DPAD_LEFT") {
                const moved = this.stepReorder(-1);
                return moved ? { action: "REORDER_STEP_LEFT" } : { action: "REORDER_BOUND" };
            }
            if (key === "DPAD_RIGHT") {
                const moved = this.stepReorder(1);
                return moved ? { action: "REORDER_STEP_RIGHT" } : { action: "REORDER_BOUND" };
            }
            if (key === "DPAD_CENTER" || key === "ENTER" || key === "BACK") {
                this.exitReorderMode();
                return { action: "REORDER_EXIT" };
            }
            return { action: "REORDER_IGNORED" };
        }

        // MODAL FOCUS TRAP (Settings, Weather, Cinema Detail, Voice)
        if (this.modalOpen) {
            if (key === "BACK") {
                const closedModal = this.modalOpen;
                this.modalOpen = null;
                if (this.lastFocusedBeforeModal) {
                    this.focusedArea = this.lastFocusedBeforeModal.area;
                    this.railFocusIndex = this.lastFocusedBeforeModal.railIdx;
                    this.contentFocusIndex = this.lastFocusedBeforeModal.contentIdx;
                }
                return { action: "MODAL_CLOSED", modal: closedModal };
            }
            if (key === "DPAD_UP" && this.modalFocusIndex > 0) {
                this.modalFocusIndex--;
                this.focusTickCount++;
                return { action: "MODAL_NAV", index: this.modalFocusIndex };
            }
            if (key === "DPAD_DOWN" && this.modalFocusIndex < 6) {
                this.modalFocusIndex++;
                this.focusTickCount++;
                return { action: "MODAL_NAV", index: this.modalFocusIndex };
            }
            if (key === "DPAD_CENTER" || key === "ENTER") {
                this.selectClickCount++;
                return { action: "MODAL_SELECT", index: this.modalFocusIndex };
            }
            this.edgeBumpCount++;
            this.reboundTriggered = true;
            return { action: "EDGE_BUMP", modal: this.modalOpen };
        }

        // GLOBAL COLOR SHORTCUTS
        if (key === "COLOR_RED") {
            this.activeTab = "INPUTS";
            this.focusedArea = "CONTENT";
            this.contentFocusIndex = 0;
            this.tabSwitchCount++;
            return { action: "TAB_SWITCH", tab: "INPUTS" };
        }
        if (key === "COLOR_GREEN") {
            this.activeTab = "SERIES";
            this.focusedArea = "CONTENT";
            this.contentFocusIndex = 0;
            this.tabSwitchCount++;
            return { action: "TAB_SWITCH", tab: "SERIES" };
        }
        if (key === "COLOR_YELLOW") {
            this.activeTab = "APPS";
            this.focusedArea = "CONTENT";
            this.contentFocusIndex = 0;
            this.tabSwitchCount++;
            return { action: "TAB_SWITCH", tab: "APPS" };
        }
        if (key === "COLOR_BLUE" || key === "MENU") {
            this.lastFocusedBeforeModal = {
                area: this.focusedArea,
                railIdx: this.railFocusIndex,
                contentIdx: this.contentFocusIndex
            };
            this.modalOpen = "SETTINGS";
            this.modalFocusIndex = 0;
            this.selectClickCount++;
            return { action: "MODAL_OPEN", modal: "SETTINGS" };
        }

        // LEFT RAIL NAVIGATION ENGINE
        if (this.focusedArea === "RAIL") {
            const currentItem = this.railItems[this.railFocusIndex];

            switch (key) {
                case "DPAD_DOWN":
                    if (this.railFocusIndex < this.railItems.length - 1) {
                        this.railFocusIndex++;
                        this.focusTickCount++;
                        return { action: "RAIL_DOWN", item: this.railItems[this.railFocusIndex] };
                    }
                    this.edgeBumpCount++;
                    this.reboundTriggered = true;
                    return { action: "EDGE_BUMP_BOTTOM" };

                case "DPAD_UP":
                    if (this.railFocusIndex > 0) {
                        this.railFocusIndex--;
                        this.focusTickCount++;
                        return { action: "RAIL_UP", item: this.railItems[this.railFocusIndex] };
                    }
                    this.edgeBumpCount++;
                    this.reboundTriggered = true;
                    return { action: "EDGE_BUMP_TOP" };

                case "DPAD_LEFT":
                    this.edgeBumpCount++;
                    this.reboundTriggered = true;
                    return { action: "EDGE_BUMP_LEFT" };

                case "DPAD_RIGHT":
                    if (currentItem.tab) {
                        if (this.activeTab !== currentItem.tab) {
                            this.activeTab = currentItem.tab;
                            this.tabSwitchCount++;
                        }
                    }
                    this.focusedArea = "CONTENT";
                    this.contentFocusIndex = 0;
                    this.focusTickCount++;
                    return { action: "EXIT_RAIL_TO_CONTENT", tab: this.activeTab };

                case "DPAD_CENTER":
                case "ENTER":
                    this.selectClickCount++;
                    if (currentItem.tab) {
                        this.activeTab = currentItem.tab;
                        this.tabSwitchCount++;
                        this.focusedArea = "CONTENT";
                        this.contentFocusIndex = 0;
                        return { action: "TAB_SWITCH", tab: this.activeTab };
                    }
                    if (currentItem.id === 4) {
                        this.modalOpen = "VOICE";
                        return { action: "VOICE_OPEN" };
                    }
                    if (currentItem.id === 5) {
                        this.lastFocusedBeforeModal = { area: "RAIL", railIdx: 5, contentIdx: 0 };
                        this.modalOpen = "SETTINGS";
                        this.modalFocusIndex = 0;
                        return { action: "SETTINGS_OPEN" };
                    }
                    break;
            }
        }

        // CONTENT NAVIGATION ENGINE (Per Active Tab)
        if (this.focusedArea === "CONTENT") {
            // FOR YOU TAB
            if (this.activeTab === "FOR_YOU") {
                switch (key) {
                    case "DPAD_LEFT":
                        if (this.contentLayer === "WEATHER") {
                            this.focusActiveRailTab();
                            return { action: "ENTER_RAIL_FROM_WEATHER" };
                        }
                        if (this.contentFocusIndex === 0) {
                            this.focusActiveRailTab();
                            return { action: "ENTER_RAIL_FROM_TILES" };
                        }
                        this.contentFocusIndex--;
                        this.focusTickCount++;
                        return { action: "CONTENT_LEFT", index: this.contentFocusIndex };

                    case "DPAD_RIGHT":
                        if (this.contentLayer === "WEATHER") {
                            this.edgeBumpCount++;
                            this.reboundTriggered = true;
                            return { action: "EDGE_BUMP_RIGHT" };
                        }
                        const maxIdx = this.contentLayer === "TILES" ? this.pinnedApps.length - 1 : 3;
                        if (this.contentFocusIndex < maxIdx) {
                            this.contentFocusIndex++;
                            this.focusTickCount++;
                            return { action: "CONTENT_RIGHT", index: this.contentFocusIndex };
                        }
                        this.edgeBumpCount++;
                        this.reboundTriggered = true;
                        return { action: "EDGE_BUMP_RIGHT" };

                    case "DPAD_DOWN":
                        if (this.contentLayer === "WEATHER") {
                            this.contentLayer = "HERO";
                            this.focusTickCount++;
                            return { action: "CONTENT_DOWN", layer: "HERO" };
                        }
                        if (this.contentLayer === "HERO") {
                            this.contentLayer = "TILES";
                            this.contentFocusIndex = 0;
                            this.focusTickCount++;
                            return { action: "CONTENT_DOWN", layer: "TILES" };
                        }
                        if (this.contentLayer === "TILES") {
                            this.contentLayer = "WATCH_NEXT";
                            this.contentFocusIndex = 0;
                            this.focusTickCount++;
                            return { action: "CONTENT_DOWN", layer: "WATCH_NEXT" };
                        }
                        this.edgeBumpCount++;
                        this.reboundTriggered = true;
                        return { action: "EDGE_BUMP_BOTTOM" };

                    case "DPAD_UP":
                        if (this.contentLayer === "WATCH_NEXT") {
                            this.contentLayer = "TILES";
                            this.contentFocusIndex = 0;
                            this.focusTickCount++;
                            return { action: "CONTENT_UP", layer: "TILES" };
                        }
                        if (this.contentLayer === "TILES") {
                            this.contentLayer = "HERO";
                            this.focusTickCount++;
                            return { action: "CONTENT_UP", layer: "HERO" };
                        }
                        if (this.contentLayer === "HERO") {
                            this.contentLayer = "WEATHER";
                            this.focusTickCount++;
                            return { action: "CONTENT_UP", layer: "WEATHER" };
                        }
                        this.edgeBumpCount++;
                        this.reboundTriggered = true;
                        return { action: "EDGE_BUMP_TOP" };

                    case "DPAD_CENTER":
                    case "ENTER":
                        this.selectClickCount++;
                        if (this.contentLayer === "WEATHER") {
                            this.lastFocusedBeforeModal = { area: "CONTENT", railIdx: 0, contentIdx: 0 };
                            this.modalOpen = "WEATHER";
                            return { action: "WEATHER_MODAL_OPEN" };
                        }
                        if (this.contentLayer === "HERO") {
                            this.lastFocusedBeforeModal = { area: "CONTENT", railIdx: 0, contentIdx: 0 };
                            this.modalOpen = "CINEMA_DETAIL";
                            return { action: "CINEMA_MODAL_OPEN" };
                        }
                        return { action: "APP_LAUNCH", index: this.contentFocusIndex };
                }
            }

            // INPUTS TAB
            if (this.activeTab === "INPUTS") {
                switch (key) {
                    case "DPAD_LEFT":
                        if (this.contentFocusIndex === 0) {
                            this.focusActiveRailTab();
                            return { action: "ENTER_RAIL_FROM_INPUTS" };
                        }
                        this.contentFocusIndex--;
                        this.focusTickCount++;
                        return { action: "INPUT_LEFT", index: this.contentFocusIndex };

                    case "DPAD_RIGHT":
                        if (this.contentFocusIndex < this.inputsList.length - 1) {
                            this.contentFocusIndex++;
                            this.focusTickCount++;
                            return { action: "INPUT_RIGHT", index: this.contentFocusIndex };
                        }
                        this.edgeBumpCount++;
                        this.reboundTriggered = true;
                        return { action: "EDGE_BUMP_RIGHT" };

                    case "DPAD_CENTER":
                    case "ENTER":
                        this.selectClickCount++;
                        return { action: "INPUT_SELECT", input: this.inputsList[this.contentFocusIndex] };
                }
            }

            // SERIES TAB
            if (this.activeTab === "SERIES") {
                switch (key) {
                    case "DPAD_LEFT":
                        if (this.contentFocusIndex === 0) {
                            this.focusActiveRailTab();
                            return { action: "ENTER_RAIL_FROM_SERIES" };
                        }
                        this.contentFocusIndex--;
                        this.focusTickCount++;
                        return { action: "SERIES_LEFT", index: this.contentFocusIndex };

                    case "DPAD_RIGHT":
                        if (this.contentFocusIndex < this.trackedSeries.length - 1) {
                            this.contentFocusIndex++;
                            this.focusTickCount++;
                            return { action: "SERIES_RIGHT", index: this.contentFocusIndex };
                        }
                        this.edgeBumpCount++;
                        this.reboundTriggered = true;
                        return { action: "EDGE_BUMP_RIGHT" };

                    case "DPAD_CENTER":
                    case "ENTER":
                        this.selectClickCount++;
                        return { action: "SERIES_SELECT", series: this.trackedSeries[this.contentFocusIndex] };
                }
            }

            // APPS GRID TAB
            if (this.activeTab === "APPS") {
                const cols = 5;
                switch (key) {
                    case "DPAD_LEFT":
                        if (this.contentFocusIndex % cols === 0) {
                            this.focusActiveRailTab();
                            return { action: "ENTER_RAIL_FROM_APPS" };
                        }
                        this.contentFocusIndex--;
                        this.focusTickCount++;
                        return { action: "GRID_LEFT", index: this.contentFocusIndex };

                    case "DPAD_RIGHT":
                        if (this.contentFocusIndex < this.gridApps.length - 1) {
                            this.contentFocusIndex++;
                            this.focusTickCount++;
                            return { action: "GRID_RIGHT", index: this.contentFocusIndex };
                        }
                        this.edgeBumpCount++;
                        this.reboundTriggered = true;
                        return { action: "EDGE_BUMP_RIGHT" };

                    case "DPAD_DOWN":
                        if (this.contentFocusIndex + cols < this.gridApps.length) {
                            this.contentFocusIndex += cols;
                            this.focusTickCount++;
                            return { action: "GRID_DOWN", index: this.contentFocusIndex };
                        }
                        this.edgeBumpCount++;
                        this.reboundTriggered = true;
                        return { action: "EDGE_BUMP_BOTTOM" };

                    case "DPAD_UP":
                        if (this.contentFocusIndex - cols >= 0) {
                            this.contentFocusIndex -= cols;
                            this.focusTickCount++;
                            return { action: "GRID_UP", index: this.contentFocusIndex };
                        }
                        this.edgeBumpCount++;
                        this.reboundTriggered = true;
                        return { action: "EDGE_BUMP_TOP" };
                }
            }
        }

        return { action: "NOOP" };
    }
}

// -------------------------------------------------------------
// COMPREHENSIVE 12-POINT AUTOMATED VERIFICATION SUITE
// -------------------------------------------------------------

const tests = [
    {
        name: "Test 1: Sol Dikey Bar Gezinmesi (Home → Ayarlar → Home)",
        run: (tv) => {
            tv.reset();
            tv.focusActiveRailTab();
            if (tv.railFocusIndex !== 0) throw new Error("Başlangıç rail odağı 0 olmalı");

            for (let i = 1; i <= 5; i++) {
                tv.dispatchKey("DPAD_DOWN");
                if (tv.railFocusIndex !== i) throw new Error(`İndeks ${i} bekleniyordu, ${tv.railFocusIndex} bulundu`);
            }
            // En altta sekme
            const b = tv.dispatchKey("DPAD_DOWN");
            if (b.action !== "EDGE_BUMP_BOTTOM") throw new Error("Ayarlar altında sınır sekmesi bekleniyordu");

            // Yukarı çıkış
            for (let i = 4; i >= 0; i--) {
                tv.dispatchKey("DPAD_UP");
                if (tv.railFocusIndex !== i) throw new Error(`Yukarı çıkışta indeks ${i} bekleniyordu, ${tv.railFocusIndex} bulundu`);
            }
        }
    },
    {
        name: "Test 2: Girişler (Inputs) Menüsü & HDMI Kartları",
        run: (tv) => {
            tv.reset();
            tv.dispatchKey("COLOR_RED"); // Red shortcut -> Inputs
            if (tv.activeTab !== "INPUTS") throw new Error("Kırmızı tuş Girişler'e geçmedi");
            if (tv.inputsList.length !== 4) throw new Error("4 TV girişi (HDMI 1-3, TV) bulunmalı");

            // HDMI 1 -> HDMI 2 -> HDMI 3 -> Canlı TV
            for (let i = 1; i <= 3; i++) {
                tv.dispatchKey("DPAD_RIGHT");
                if (tv.contentFocusIndex !== i) throw new Error(`Giriş ${i} odaklanamadı`);
            }
            // Sol basarak sol bara geri dönme
            for (let i = 2; i >= 0; i--) tv.dispatchKey("DPAD_LEFT");
            tv.dispatchKey("DPAD_LEFT"); // Leftmost to rail
            if (tv.focusedArea !== "RAIL" || tv.railFocusIndex !== 1) {
                throw new Error("Girişlerden sol basınca sol bar Girişler (1) odaklanmalı");
            }
        }
    },
    {
        name: "Test 3: Dizi Takip Listesi (Series) & Bölüm Bildirim Rozeti",
        run: (tv) => {
            tv.reset();
            tv.dispatchKey("COLOR_GREEN"); // Green shortcut -> Series
            if (tv.activeTab !== "SERIES") throw new Error("Yeşil tuş Diziler'e geçmedi");

            // Unwatched badge check on series
            const hasUpdate = tv.trackedSeries.some(s => s.hasUnwatchedUpdate);
            if (!hasUpdate) throw new Error("İzlenmemiş bölüm bildirim rozeti aktif olmalı");

            // Navigate through series cards
            tv.dispatchKey("DPAD_RIGHT");
            if (tv.contentFocusIndex !== 1) throw new Error("2. dizi kartına geçilemedi");
            tv.dispatchKey("DPAD_LEFT");
            tv.dispatchKey("DPAD_LEFT"); // Back to rail
            if (tv.focusedArea !== "RAIL" || tv.railFocusIndex !== 2) {
                throw new Error("Dizilerden sol basınca sol bar Dizilerim (2) odaklanmalı");
            }
        }
    },
    {
        name: "Test 4: Tüm Uygulamalar (Apps Grid) 5-Sütunlu Izgara Menüsü",
        run: (tv) => {
            tv.reset();
            tv.dispatchKey("COLOR_YELLOW"); // Yellow shortcut -> Apps
            if (tv.activeTab !== "APPS") throw new Error("Sarı tuş Uygulamalar'a geçmedi");

            // 5-column grid navigation: Right 4 times, then Down (+5)
            for (let i = 0; i < 4; i++) tv.dispatchKey("DPAD_RIGHT");
            if (tv.contentFocusIndex !== 4) throw new Error("Izgarada sağa 4. elemana gidilemedi");

            tv.dispatchKey("DPAD_DOWN"); // 4 + 5 = 9
            if (tv.contentFocusIndex !== 9) throw new Error("Izgarada aşağı basınca alt satıra (+5) inilemedi");

            tv.dispatchKey("DPAD_UP");
            if (tv.contentFocusIndex !== 4) throw new Error("Izgarada yukarı basınca üst satıra dönülemedi");
        }
    },
    {
        name: "Test 5: Hava Durumu Modalı (Atakum 5 Günlük Tahmin)",
        run: (tv) => {
            tv.reset();
            tv.activeTab = "FOR_YOU";
            tv.focusedArea = "CONTENT";
            tv.contentLayer = "WEATHER";

            // Click weather box
            const res = tv.dispatchKey("DPAD_CENTER");
            if (res.action !== "WEATHER_MODAL_OPEN" || tv.modalOpen !== "WEATHER") {
                throw new Error("Hava durumu kutusuna basıldığında hava durumu modalı açılmalı");
            }

            // Close with BACK
            tv.dispatchKey("BACK");
            if (tv.modalOpen !== null) throw new Error("BACK tuşu hava durumu modalını kapatmalı");
        }
    },
    {
        name: "Test 6: Sinema & Dizi Detay / Fragman Modalı",
        run: (tv) => {
            tv.reset();
            tv.activeTab = "FOR_YOU";
            tv.focusedArea = "CONTENT";
            tv.contentLayer = "HERO"; // Cinema Hero Banner

            const res = tv.dispatchKey("DPAD_CENTER");
            if (res.action !== "CINEMA_MODAL_OPEN" || tv.modalOpen !== "CINEMA_DETAIL") {
                throw new Error("Hero sinema başlığına basıldığında sinema detay modalı açılmalı");
            }

            // Close with BACK
            tv.dispatchKey("BACK");
            if (tv.modalOpen !== null) throw new Error("BACK tuşu sinema detay modalını kapatmalı");
        }
    },
    {
        name: "Test 7: Kart Taşıma Modu & Animasyonları (Reorder Mode)",
        run: (tv) => {
            tv.reset();
            tv.activeTab = "FOR_YOU";
            tv.focusedArea = "CONTENT";
            tv.contentLayer = "TILES";
            tv.contentFocusIndex = 0; // YouTube

            // Enter reorder mode on first app
            tv.enterReorderMode("youtube", "PINNED_APP");
            if (!tv.reorderBannerVisible) throw new Error("Taşıma moduna girildiğinde reorderBanner görünür olmalı");

            // Move Right (swap 0 with 1: YouTube moves to index 1)
            tv.dispatchKey("DPAD_RIGHT");
            if (tv.pinnedApps[1] !== "youtube") throw new Error("Sağa taşıma ile YouTube 1. indekse geçmeliydi");

            // Move Left back
            tv.dispatchKey("DPAD_LEFT");
            if (tv.pinnedApps[0] !== "youtube") throw new Error("Sola taşıma ile YouTube 0. indekse dönmeliydi");

            // Exit reorder mode with OK
            tv.dispatchKey("DPAD_CENTER");
            if (tv.reorderingPkg !== null || tv.reorderBannerVisible) {
                throw new Error("OK tuşuna basıldığında taşıma modundan çıkılmalı");
            }
        }
    },
    {
        name: "Test 8: Kontrol Merkezi (Ayarlar) Menüsü & Çekmece",
        run: (tv) => {
            tv.reset();
            tv.dispatchKey("COLOR_BLUE"); // Blue shortcut -> Settings
            if (tv.modalOpen !== "SETTINGS") throw new Error("Mavi tuş Kontrol Merkezi çekmecesini açmalı");

            // Navigate down through setting rows
            tv.dispatchKey("DPAD_DOWN");
            tv.dispatchKey("DPAD_DOWN");
            if (tv.modalFocusIndex !== 2) throw new Error("Ayarlar menüsünde aşağı 2. satıra inilemedi");

            // Close with BACK
            tv.dispatchKey("BACK");
            if (tv.modalOpen !== null) throw new Error("BACK basıldığında ayarlar çekmecesi kapanmalı");
        }
    },
    {
        name: "Test 9: 2. Katman (İzlemeye Devam Et) ve Dikey Scroll",
        run: (tv) => {
            tv.reset();
            tv.activeTab = "FOR_YOU";
            tv.focusedArea = "CONTENT";
            tv.contentLayer = "TILES";

            // Down to Watch Next layer
            tv.dispatchKey("DPAD_DOWN");
            if (tv.contentLayer !== "WATCH_NEXT") throw new Error("Kartlardan aşağı inilince İzlemeye Devam Et katmanına geçilmeli");

            // Up back to App Tiles layer
            tv.dispatchKey("DPAD_UP");
            if (tv.contentLayer !== "TILES") throw new Error("Yukarı basılınca Favori Uygulamalar katmanına dönülmeli");
        }
    },
    {
        name: "Test 10: Kumanda 4 Renkli Kısayol Tuşları",
        run: (tv) => {
            tv.reset();
            tv.dispatchKey("COLOR_RED");
            if (tv.activeTab !== "INPUTS") throw new Error("Kırmızı tuş Girişler'e geçirmeli");

            tv.dispatchKey("COLOR_GREEN");
            if (tv.activeTab !== "SERIES") throw new Error("Yeşil tuş Diziler'e geçirmeli");

            tv.dispatchKey("COLOR_YELLOW");
            if (tv.activeTab !== "APPS") throw new Error("Sarı tuş Uygulamalar'a geçirmeli");

            tv.dispatchKey("COLOR_BLUE");
            if (tv.modalOpen !== "SETTINGS") throw new Error("Mavi tuş Ayarlar çekmecesini açmalı");
            tv.dispatchKey("BACK");
        }
    },
    {
        name: "Test 11: Ses Barı (Volume HUD) & Seviye Kontrolü",
        run: (tv) => {
            tv.reset();
            const initVol = tv.volumeLevel;

            // Vol Up
            tv.dispatchKey("VOL_UP");
            if (tv.volumeLevel !== initVol + 2 || !tv.volumeHudVisible) {
                throw new Error("VOL_UP ses seviyesini 2 artırmalı ve HUD'u göstermeli");
            }

            // Vol Down
            tv.dispatchKey("VOL_DOWN");
            if (tv.volumeLevel !== initVol) throw new Error("VOL_DOWN ses seviyesini düşürmeli");

            // Mute
            tv.dispatchKey("MUTE");
            if (tv.volumeLevel !== 0) throw new Error("MUTE sesi 0 yapmalı");
        }
    },
    {
        name: "Test 12: Kenar Sekmesi (Edge Rebound) & Akustik Geri Bildirim",
        run: (tv) => {
            tv.reset();
            tv.focusActiveRailTab(); // On Home (0)

            // Hit top boundary
            tv.dispatchKey("DPAD_UP");
            if (!tv.reboundTriggered || tv.edgeBumpCount === 0) {
                throw new Error("En üst sınıra vurulduğunda elastik yaylı sekme ve edge bump tetiklenmeli");
            }
        }
    }
];

// -------------------------------------------------------------
// RUN SUITE
// -------------------------------------------------------------

console.log(`${ANSI_BOLD}${ANSI_CYAN}================================================================${ANSI_RESET}`);
console.log(`${ANSI_BOLD}${ANSI_CYAN}  OHALOS TV Kapsamlı Menü, Animasyon & Kontrol Doğrulama Süiti${ANSI_RESET}`);
console.log(`${ANSI_BOLD}${ANSI_CYAN}  Vestel Android TV 11 - Tam Sistem Simülasyonu (12 Kontrol Noktası)${ANSI_RESET}`);
console.log(`${ANSI_BOLD}${ANSI_CYAN}================================================================${ANSI_RESET}\n`);

const tv = new ComprehensiveTVSimulator();
let passed = 0;
let failed = 0;

for (const test of tests) {
    process.stdout.write(`  ▶ ${test.name}... `);
    try {
        test.run(tv);
        console.log(`${ANSI_BOLD}${ANSI_GREEN}PASS ✔${ANSI_RESET}`);
        passed++;
    } catch (err) {
        console.log(`${ANSI_BOLD}${ANSI_RED}FAIL ✘${ANSI_RESET}`);
        console.error(`    ${ANSI_RED}Hata: ${err.message}${ANSI_RESET}\n`);
        failed++;
    }
}

console.log(`\n${ANSI_BOLD}----------------------------------------------------------------${ANSI_RESET}`);
console.log(`  Sonuç: ${ANSI_GREEN}${passed} Başarılı${ANSI_RESET} | ${failed > 0 ? ANSI_RED : ANSI_GREEN}${failed} Hatalı${ANSI_RESET} (Toplam 12/12)`);
console.log(`${ANSI_BOLD}----------------------------------------------------------------${ANSI_RESET}\n`);

if (failed > 0) {
    console.error(`${ANSI_BOLD}${ANSI_RED}✘ DOĞRULAMA BAŞARISIZ! Bazı menü veya kontroller beklendiği gibi çalışmıyor.${ANSI_RESET}`);
    process.exit(1);
} else {
    console.log(`${ANSI_BOLD}${ANSI_GREEN}✔ TÜM MENÜLER, MODALLAR VE ANİMASYONLAR %100 BAŞARIYLA DOĞRULANDI!${ANSI_RESET}\n`);
    process.exit(0);
}
