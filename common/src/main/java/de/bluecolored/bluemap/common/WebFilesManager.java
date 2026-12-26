/*
 * This file is part of BlueMap, licensed under the MIT License (MIT).
 *
 * Copyright (c) Blue (Lukas Rieger) <https://bluecolored.de>
 * Copyright (c) contributors
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package de.bluecolored.bluemap.common;

import com.google.gson.FieldNamingPolicy;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import de.bluecolored.bluemap.common.config.MapConfig;
import de.bluecolored.bluemap.common.config.WebappConfig;
import de.bluecolored.bluemap.core.BlueMap;
import de.bluecolored.bluemap.core.logger.Logger;
import de.bluecolored.bluemap.core.resources.adapter.ResourcesGson;
import de.bluecolored.bluemap.core.util.FileHelper;

import java.io.*;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.zip.ZipInputStream;

public class WebFilesManager {

    private static final Gson GSON = ResourcesGson.addAdapter(new GsonBuilder())
            .setFieldNamingPolicy(FieldNamingPolicy.IDENTITY)
            //.setPrettyPrinting() // enable pretty printing for easy editing
            .create();

    private final Path webRoot;
    private Settings settings;

    public WebFilesManager(Path webRoot) {
        this.webRoot = webRoot;
        this.settings = new Settings();
    }

    public Path getSettingsFile() {
        return webRoot.resolve("settings.json");
    }

    public void loadSettings() throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(getSettingsFile())) {
            this.settings = GSON.fromJson(reader, Settings.class);
        }
    }

    public void saveSettings() throws IOException {
        FileHelper.createDirectories(getSettingsFile().getParent());
        try (BufferedWriter writer = Files.newBufferedWriter(getSettingsFile(),
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            GSON.toJson(this.settings, writer);
        }
    }

    public Set<String> getScripts() {
        return this.settings.scripts;
    }

    public Set<String> getStyles() {
        return this.settings.styles;
    }

    public void setFrom(WebappConfig webappConfig) {
        this.settings.setFrom(webappConfig);
    }

    public void setFrom(Map<String, MapConfig> mapConfigs) {
        this.settings.maps.clear();
        addFrom(mapConfigs);
    }

    public void addFrom(WebappConfig webappConfig) {
        this.settings.addFrom(webappConfig);
    }

    public void addFrom(Map<String, MapConfig> mapConfigs) {
        mapConfigs.entrySet().stream()
                .sorted(Map.Entry.comparingByValue(Comparator.comparing(MapConfig::getSorting)))
                .map(Map.Entry::getKey)
                .forEach(this.settings.maps::add);
    }

    public boolean filesNeedUpdate() throws IOException {
        Path index = webRoot.resolve("index.html");
        if (!Files.exists(index)) return true;
        String html = Files.readString(index);
        return !html.contains("name=\"greenmap-surface\" content=\"gmc1\"")
                || !html.contains("name=\"version\" content=\"" + BlueMap.VERSION + "\"");
    }

    public void updateFiles() throws IOException {
        URL zippedWebapp = getClass().getResource("/de/bluecolored/bluemap/webapp.zip");
        if (zippedWebapp == null) throw new IOException("Failed to open bundled webapp.");

        Files.createDirectories(webRoot);
        Path index = webRoot.resolve("index.html");
        if (!Files.exists(index)) {
            FileHelper.extractZipFile(zippedWebapp, webRoot, StandardCopyOption.REPLACE_EXISTING);
            return;
        }

        // Install the matching viewer without replacing a customized SQL bridge,
        // translations, scripts or map data. Publish the new index last.
        byte[] html = null;
        try (ZipInputStream zip = new ZipInputStream(zippedWebapp.openStream())) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.isDirectory()) continue;
                if (entry.getName().equals("index.html")) html = zip.readAllBytes();
                if (!entry.getName().startsWith("assets/")) continue;
                Path target = webRoot.resolve(entry.getName()).normalize();
                if (!target.startsWith(webRoot.resolve("assets").normalize())) throw new IOException("Invalid asset path");
                Files.createDirectories(target.getParent());
                Files.copy(zip, target, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        if (html == null) throw new IOException("Bundled webapp is missing index.html");
        Path backup = webRoot.resolve("index.html.before-greenmap");
        if (!Files.exists(backup)) Files.copy(index, backup);
        Files.write(index, html);
    }

    @SuppressWarnings({"FieldMayBeFinal", "FieldCanBeLocal", "unused", "MismatchedQueryAndUpdateOfCollection"})
    private static class Settings {

        private String version = BlueMap.VERSION;

        private boolean useCookies = true;

        private boolean defaultToFlatView = false;

        private String startLocation = null;

        private float resolutionDefault = 1;

        private int minZoomDistance = 5;
        private int maxZoomDistance = 100000;

        private int hiresSliderMax = 500;
        private int hiresSliderDefault = 200;
        private int hiresSliderMin = 50;

        private int lowresSliderMax = 10000;
        private int lowresSliderDefault = 2000;
        private int lowresSliderMin = 500;

        private String mapDataRoot = "maps";
        private String liveDataRoot = "maps";

        private boolean clientDecompression = false;

        private Set<String> maps = new LinkedHashSet<>();
        private Set<String> scripts = new LinkedHashSet<>();
        private Set<String> styles = new LinkedHashSet<>();

        public void setFrom(WebappConfig config) {
            this.useCookies = config.isUseCookies();
            this.defaultToFlatView = config.isDefaultToFlatView();
            this.startLocation = config.getStartLocation().orElse(null);
            this.resolutionDefault = config.getResolutionDefault();

            this.minZoomDistance = config.getMinZoomDistance();
            this.maxZoomDistance = config.getMaxZoomDistance();

            this.hiresSliderMax = config.getHiresSliderMax();
            this.hiresSliderDefault = config.getHiresSliderDefault();
            this.hiresSliderMin = config.getHiresSliderMin();

            this.lowresSliderMax = config.getLowresSliderMax();
            this.lowresSliderDefault = config.getLowresSliderDefault();
            this.lowresSliderMin = config.getLowresSliderMin();

            this.mapDataRoot = config.getMapDataRoot();
            this.liveDataRoot = config.getLiveDataRoot();

            this.styles.clear();
            this.scripts.clear();

            this.clientDecompression = config.isClientDecompression();

            addFrom(config);
        }

        public void addFrom(WebappConfig config) {
            Set<String> scripts = config.getScripts();
            for (String script : scripts) {
                this.scripts.add(script);
                Logger.global.logDebug("Registering script from Webapp Config: " + script);
            }

            Set<String> styles = config.getStyles();
            for (String style : styles) {
                this.styles.add(style);
                Logger.global.logDebug("Registering style from Webapp Config: " + style);
            }
        }

    }

}
