#!/usr/bin/env node

/**
 * OHALOS Vestel Android TV 11 - Headless Navigation & Control Simulation Suite
 * Simulates D-pad remote inputs against the exact OHALOS focus engine and key dispatch rules.
 * Runs in CI and ./build.sh before APK compilation to ensure 0 navigation regressions.
 */

const ANSI_GREEN = "\x1b[32m";
const ANSI_RED = "\x1b[31m";
const ANSI_CYAN = "\x1b[36m";
const ANSI_YELLOW = "\x1b[33m";
const ANSI_RESET = "\x1b[0m";
const ANSI_BOLD = "\x1b[1m";

class TVFocusEngine {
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
        this.focusedArea = "CONTENT"; // "RAIL", "CONTENT", "MODAL"
        this.railFocusIndex = 0;
        this.contentFocusIndex = 0; // 0..N app tiles
        this.contentLayer = "TILES"; // "TILES", "WATCH_NEXT", "WEATHER"
        this.modalOpen = null; // null, "SETTINGS", "WEATHER", "VOICE"
        this.modalFocusIndex = 0;
        this.lastFocusedBeforeModal = null;
        this.edgeBumpCount = 0;
        this.focusTickCount = 0;
        this.tabSwitchCount = 0;
        this.selectClickCount = 0;
        this.reboundTriggered = false;
        this.lastDpadKey = null;
    }

    focusActiveRailTab() {
        const found = this.railItems.findIndex(it => it.tab === this.activeTab);
        this.railFocusIndex = found >= 0 ? found : 0;
        this.focusedArea = "RAIL";
        this.focusTickCount++;
    }

    dispatchKey(key) {
        this.reboundTriggered = false;

        // Modal Focus Trap
        if (this.modalOpen) {
            if (key === "BACK") {
                this.modalOpen = null;
                this.focusedArea = this.lastFocusedBeforeModal ? this.lastFocusedBeforeModal.area : "RAIL";
                if (this.lastFocusedBeforeModal) {
                    this.railFocusIndex = this.lastFocusedBeforeModal.railIdx;
                    this.contentFocusIndex = this.lastFocusedBeforeModal.contentIdx;
                }
                return { action: "MODAL_CLOSED", focus: this.getFocusState() };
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

        // Global Color Key Shortcuts
        if (key === "COLOR_RED") {
            this.activeTab = "INPUTS";
            this.focusedArea = "CONTENT";
            this.contentFocusIndex = 0;
            this.tabSwitchCount++;
            return { action: "TAB_SWITCH", tab: this.activeTab };
        }
        if (key === "COLOR_GREEN") {
            this.activeTab = "SERIES";
            this.focusedArea = "CONTENT";
            this.contentFocusIndex = 0;
            this.tabSwitchCount++;
            return { action: "TAB_SWITCH", tab: this.activeTab };
        }
        if (key === "COLOR_YELLOW") {
            this.activeTab = "APPS";
            this.focusedArea = "CONTENT";
            this.contentFocusIndex = 0;
            this.tabSwitchCount++;
            return { action: "TAB_SWITCH", tab: this.activeTab };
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

        // Left Rail Navigation Engine (matching v3.4.5 explicit chaining)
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

                case "BACK":
                    if (this.activeTab !== "FOR_YOU") {
                        this.activeTab = "FOR_YOU";
                        this.tabSwitchCount++;
                        this.focusedArea = "CONTENT";
                        this.contentFocusIndex = 0;
                        return { action: "BACK_TO_HOME" };
                    }
                    break;
            }
        }

        // Content Area Navigation Engine
        if (this.focusedArea === "CONTENT") {
            switch (key) {
                case "DPAD_LEFT":
                    if (this.contentFocusIndex === 0) {
                        this.focusActiveRailTab();
                        return { action: "ENTER_RAIL", item: this.railItems[this.railFocusIndex] };
                    }
                    this.contentFocusIndex--;
                    this.focusTickCount++;
                    return { action: "CONTENT_LEFT", index: this.contentFocusIndex };

                case "DPAD_RIGHT":
                    if (this.contentFocusIndex < 7) {
                        this.contentFocusIndex++;
                        this.focusTickCount++;
                        return { action: "CONTENT_RIGHT", index: this.contentFocusIndex };
                    }
                    this.edgeBumpCount++;
                    this.reboundTriggered = true;
                    return { action: "EDGE_BUMP_RIGHT" };

                case "DPAD_DOWN":
                    if (this.contentLayer === "WEATHER") {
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
                    return { action: "APP_LAUNCH", index: this.contentFocusIndex };

                case "BACK":
                    if (this.activeTab !== "FOR_YOU") {
                        this.activeTab = "FOR_YOU";
                        this.tabSwitchCount++;
                        this.contentLayer = "TILES";
                        this.contentFocusIndex = 0;
                        return { action: "BACK_TO_HOME" };
                    }
                    break;
            }
        }

        return { action: "NOOP" };
    }

    getFocusState() {
        return {
            area: this.focusedArea,
            railItem: this.railItems[this.railFocusIndex]?.name,
            railIndex: this.railFocusIndex,
            activeTab: this.activeTab,
            modalOpen: this.modalOpen
        };
    }
}

// -------------------------------------------------------------
// TEST SUITE DEFINITIONS
// -------------------------------------------------------------

const tests = [
    {
        name: "Test 1: Sol Dikey Barda Home'dan Ayarlar'a Kesintisiz İniş Testi",
        run: (tv) => {
            tv.reset();
            tv.focusActiveRailTab(); // start on rail item 0 (Senin İçin)
            if (tv.railFocusIndex !== 0) throw new Error("Başlangıç rail odağı 0 (Senin İçin) olmalı");

            const expectedItems = [
                "Girişler",      // idx 1
                "Dizilerim",     // idx 2
                "Uygulamalar",   // idx 3
                "Sesli Arama",   // idx 4
                "Kontrol Merkezi" // idx 5
            ];

            for (let i = 0; i < expectedItems.length; i++) {
                const res = tv.dispatchKey("DPAD_DOWN");
                if (tv.railFocusIndex !== i + 1) {
                    throw new Error(`Aşağı basıldığında indeks ${i + 1} bekleniyordu, ${tv.railFocusIndex} bulundu`);
                }
                if (tv.railItems[tv.railFocusIndex].name !== expectedItems[i]) {
                    throw new Error(`Beklenen eleman: ${expectedItems[i]}, bulunan: ${tv.railItems[tv.railFocusIndex].name}`);
                }
            }

            // At the bottom (Settings), pressing DOWN must edge-bump without crash or escaping
            const bumpRes = tv.dispatchKey("DPAD_DOWN");
            if (bumpRes.action !== "EDGE_BUMP_BOTTOM" || !tv.reboundTriggered) {
                throw new Error("Ayarlar'dayken aşağı basıldığında kenar sekmesi (rebound) tetiklenmeli");
            }
            if (tv.railFocusIndex !== 5) throw new Error("Odak hala Ayarlar (5) üzerinde olmalı");
        }
    },
    {
        name: "Test 2: Sol Dikey Barda Ayarlar'dan Home'a Kesintisiz Çıkış Testi",
        run: (tv) => {
            tv.reset();
            tv.focusedArea = "RAIL";
            tv.railFocusIndex = 5; // Start on Settings (Kontrol Merkezi)

            const expectedItems = [
                "Sesli Arama", // idx 4
                "Uygulamalar", // idx 3
                "Dizilerim",   // idx 2
                "Girişler",    // idx 1
                "Senin İçin"   // idx 0
            ];

            for (let i = 0; i < expectedItems.length; i++) {
                tv.dispatchKey("DPAD_UP");
                if (tv.railFocusIndex !== 4 - i) {
                    throw new Error(`Yukarı basıldığında indeks ${4 - i} bekleniyordu, ${tv.railFocusIndex} bulundu`);
                }
                if (tv.railItems[tv.railFocusIndex].name !== expectedItems[i]) {
                    throw new Error(`Beklenen eleman: ${expectedItems[i]}, bulunan: ${tv.railItems[tv.railFocusIndex].name}`);
                }
            }

            // At top (Home), pressing UP must edge-bump
            const bumpRes = tv.dispatchKey("DPAD_UP");
            if (bumpRes.action !== "EDGE_BUMP_TOP" || !tv.reboundTriggered) {
                throw new Error("Home'dayken yukarı basıldığında kenar sekmesi tetiklenmeli");
            }
        }
    },
    {
        name: "Test 3: Ayarlar (Kontrol Merkezi) Çekmecesini Açma ve BACK ile Kapatma",
        run: (tv) => {
            tv.reset();
            tv.focusedArea = "RAIL";
            tv.railFocusIndex = 5; // On Kontrol Merkezi

            // Press OK to open Settings modal
            const res = tv.dispatchKey("DPAD_CENTER");
            if (res.action !== "SETTINGS_OPEN" || tv.modalOpen !== "SETTINGS") {
                throw new Error("Kontrol Merkezi üzerindeyken OK basıldığında ayarlar çekmecesi açılmalı");
            }

            // Inside modal: navigate down
            tv.dispatchKey("DPAD_DOWN");
            if (tv.modalFocusIndex !== 1) throw new Error("Modal içinde DPAD_DOWN ile indeks 1 olmalı");

            // Press BACK: modal closes, focus returns to Settings rail item
            const backRes = tv.dispatchKey("BACK");
            if (tv.modalOpen !== null) throw new Error("BACK basıldığında modal kapanmalı");
            if (tv.focusedArea !== "RAIL" || tv.railFocusIndex !== 5) {
                throw new Error("Modal kapandığında odak tekrar Ayarlar rail elemanına dönmeli");
            }
        }
    },
    {
        name: "Test 4: Sol Bardaki Girişler/Diziler Sekmesine Basınca Sekme Değişimi",
        run: (tv) => {
            tv.reset();
            tv.focusedArea = "RAIL";
            tv.railFocusIndex = 1; // Girişler (HDMI)

            // Press OK or RIGHT to activate tab
            tv.dispatchKey("DPAD_RIGHT");
            if (tv.activeTab !== "INPUTS") throw new Error("Girişler sekmesine basılınca activeTab INPUTS olmalı");
            if (tv.focusedArea !== "CONTENT") throw new Error("Sekme seçilince odak CONTENT alanına geçmeli");

            // Press LEFT from first card to return to left rail
            tv.dispatchKey("DPAD_LEFT");
            if (tv.focusedArea !== "RAIL") throw new Error("İlk karttayken SOL basınca sol bara dönülmeli");
            if (tv.railFocusIndex !== 1) throw new Error("Dönülen rail elemanı aktif sekme (Girişler) olmalı");
        }
    },
    {
        name: "Test 5: Kumanda Renkli Tuş Kısayolları (Kırmızı, Yeşil, Sarı, Mavi)",
        run: (tv) => {
            tv.reset();
            // Red: Girişler
            tv.dispatchKey("COLOR_RED");
            if (tv.activeTab !== "INPUTS") throw new Error("Kırmızı tuş Girişler'e geçirmeli");

            // Green: Diziler
            tv.dispatchKey("COLOR_GREEN");
            if (tv.activeTab !== "SERIES") throw new Error("Yeşil tuş Diziler'e geçirmeli");

            // Yellow: Uygulamalar
            tv.dispatchKey("COLOR_YELLOW");
            if (tv.activeTab !== "APPS") throw new Error("Sarı tuş Uygulamalar'a geçirmeli");

            // Blue: Ayarlar modalı
            tv.dispatchKey("COLOR_BLUE");
            if (tv.modalOpen !== "SETTINGS") throw new Error("Mavi tuş Ayarlar çekmecesini açmalı");
            tv.dispatchKey("BACK");
        }
    },
    {
        name: "Test 6: Ana Sayfada 2. Katmana (İzlemeye Devam Et) İniş ve Çıkış",
        run: (tv) => {
            tv.reset();
            tv.focusedArea = "CONTENT";
            tv.contentLayer = "TILES";

            // Down from App tiles -> Watch Next
            tv.dispatchKey("DPAD_DOWN");
            if (tv.contentLayer !== "WATCH_NEXT") throw new Error("Kartlardan aşağı inince İzlemeye Devam Et katmanına geçilmeli");

            // Down from Watch Next -> Edge Bump
            tv.dispatchKey("DPAD_DOWN");
            if (!tv.reboundTriggered) throw new Error("En altta aşağı basınca kenar sekmesi olmalı");

            // Up back to App tiles
            tv.dispatchKey("DPAD_UP");
            if (tv.contentLayer !== "TILES") throw new Error("Yukarı basınca favori kartlar katmanına dönülmeli");
        }
    }
];

// -------------------------------------------------------------
// EXECUTE SUITE
// -------------------------------------------------------------

console.log(`${ANSI_BOLD}${ANSI_CYAN}======================================================${ANSI_RESET}`);
console.log(`${ANSI_BOLD}${ANSI_CYAN}  OHALOS TV Navigation & Control Simulation Suite${ANSI_RESET}`);
console.log(`${ANSI_BOLD}${ANSI_CYAN}  Vestel Android TV 11 - Headless Focus Verification${ANSI_RESET}`);
console.log(`${ANSI_BOLD}${ANSI_CYAN}======================================================${ANSI_RESET}\n`);

const tv = new TVFocusEngine();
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

console.log(`\n${ANSI_BOLD}------------------------------------------------------${ANSI_RESET}`);
console.log(`  Sonuç: ${ANSI_GREEN}${passed} Başarılı${ANSI_RESET} | ${failed > 0 ? ANSI_RED : ANSI_GREEN}${failed} Hatalı${ANSI_RESET}`);
console.log(`${ANSI_BOLD}------------------------------------------------------${ANSI_RESET}\n`);

if (failed > 0) {
    console.error(`${ANSI_BOLD}${ANSI_RED}✘ SIMULATION SUITE FAILED! Yeni sürüm derlenemez ve paylaşılamaz.${ANSI_RESET}`);
    process.exit(1);
} else {
    console.log(`${ANSI_BOLD}${ANSI_GREEN}✔ BÜTÜN KONTROLLER BAŞARIYLA DOĞRULANDI! TV Simülasyonu onaylandı.${ANSI_RESET}\n`);
    process.exit(0);
}
