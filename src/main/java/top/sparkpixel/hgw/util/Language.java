package top.sparkpixel.hgw.util;

import top.sparkpixel.hgw.HappyGhastWar;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.logging.Logger;
import java.util.stream.Collectors;

public class Language {
    private final HappyGhastWar main;
    private File file;
    private YamlConfiguration config;
    private final Logger logger;
    private String name;

    public Language(HappyGhastWar ghastWar){
        this.main = ghastWar;
        this.logger = ghastWar.getLogger();
    }

    public void loadLanguage(String name){
        this.name = name;
        try{
            file = new File(main.getDataFolder()+"/languages",name);
            if (!file.exists()){
                main.saveResource("languages/"+name,false);
            }
            config = YamlConfiguration.loadConfiguration(file);
            config.save(file);
            logger.info("Successfully loaded language " + name);
        } catch (IOException e) {
            logger.severe("Failed to load language "+name);
            throw new RuntimeException(e);
        }

    }

    public File getFile() {
        return file;
    }

    public YamlConfiguration getConfig() {
        return config;
    }

    public void reload(){
        if (config == null){
            return;
        }
        try {
            config.load(file);
            logger.info("Successfully reloaded language " + name);
        } catch (InvalidConfigurationException | IOException e) {
            logger.severe("Failed to reload language "+name);
            throw new RuntimeException(e);
        }
    }

    public String getRawContent(String key){
        return config.getString(key);
    }

    /**
     * Get language text (MiniMessage tag format).
     * Legacy {@code &x} colour codes in old language packs are converted to the corresponding tags automatically; a missing key falls back to the key itself to avoid an NPE.
     * Send it via {@link Text#send} / {@link Text#mm}; convert it with {@link Text#legacy} before feeding it to legacy APIs such as scoreboards.
     */
    public String getContent(String key){
        String raw = config.getString(key);
        // When the key is missing from the language pack, fall back to the key itself to avoid an NPE
        if (raw == null){
            return key;
        }
        return Text.legacyToTag(raw);
    }

    public List<String> getList(String key){
        return config.getStringList(key);
    }

    /** Get a list of language texts (MiniMessage tag format, same as {@link #getContent}) */
    public List<String> getTranslatedList(String key){
        List<String> list = config.getStringList(key);
        return list.stream().map(Text::legacyToTag).collect(Collectors.toList());
    }
}
