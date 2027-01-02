package net.md_5.bungee.api.plugin;

import com.google.common.base.Preconditions;
import net.md_5.bungee.api.ProxyServer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.commons.SimpleRemapper;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.security.CodeSource;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.logging.Level;
import java.util.zip.ZipFile;

public class PluginClassloader extends URLClassLoader {

    private static final Set<PluginClassloader> allLoaders = new CopyOnWriteArraySet<>();

    // old class -> new class, nested classes have to be listed separately
    private static final Map<String, String> MAPPINGS = Map.of(
            "org/spongepowered/configurate/yaml/NodeStyle", "org/geysermc/configurate/yaml/NodeStyle",
            "org/spongepowered/configurate/yaml/YamlConfigurationFormat", "org/geysermc/configurate/yaml/YamlConfigurationFormat",
            "org/spongepowered/configurate/yaml/YamlConfigurationLoader", "org/geysermc/configurate/yaml/YamlConfigurationLoader",
            "org/spongepowered/configurate/yaml/YamlConfigurationLoader$Builder", "org/geysermc/configurate/yaml/YamlConfigurationLoader$Builder"
    );

    private static final Remapper REMAPPER = new SimpleRemapper(Opcodes.ASM9, MAPPINGS);

    static {
        ClassLoader.registerAsParallelCapable();
    }

    private final ProxyServer proxy;
    private final PluginDescription desc;
    private final URL jarUrl;
    private final JarFile jar;
    private final Manifest manifest;
    private Plugin plugin;

    public PluginClassloader(ProxyServer proxy, PluginDescription desc, File file) throws IOException {
        super(new URL[]{file.toURI().toURL()});
        this.proxy = proxy;
        this.desc = desc;
        this.jarUrl = file.toURI().toURL();
        this.jar = new JarFile(file, true, ZipFile.OPEN_READ, JarFile.runtimeVersion());
        this.manifest = this.jar.getManifest();
        allLoaders.add(this);
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        return loadClass0(name, resolve, true);
    }

    private Class<?> loadClass0(String name, boolean resolve, boolean checkOther) throws ClassNotFoundException {
        try {
            return super.loadClass(name, resolve);
        } catch (ClassNotFoundException ex) {
        }
        if (checkOther) {
            for (PluginClassloader loader : allLoaders) {
                if (loader != this) {
                    try {
                        return loader.loadClass0(name, resolve, false);
                    } catch (ClassNotFoundException ex) {
                    }
                }
            }
        }
        throw new ClassNotFoundException(name);
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        String path = name.replace('.', '/') + ".class";
        JarEntry entry = this.jar.getJarEntry(path);
        if (entry == null) {
            return super.findClass(name);
        }

        byte[] classBytes;
        try (InputStream in = this.jar.getInputStream(entry)) {
            classBytes = in.readAllBytes();
        } catch (IOException e) {
            throw new ClassNotFoundException(name, e);
        }

        try {
            classBytes = remap(path, classBytes);
        } catch (Exception e) {
            this.proxy.getLogger().log(Level.SEVERE, "Error trying to remap class " + path, e);
        }

        int packageEnd = name.lastIndexOf('.');
        if (packageEnd != -1) {
            definePackageIfAbsent(name.substring(0, packageEnd));
        }

        CodeSource codeSource = new CodeSource(this.jarUrl, entry.getCodeSigners());
        return defineClass(name, classBytes, 0, classBytes.length, codeSource);
    }

    void init(Plugin plugin) {
        Preconditions.checkArgument(plugin != null, "plugin");
        Preconditions.checkArgument(plugin.getClass().getClassLoader() == this, "Plugin has incorrect ClassLoader");
        Preconditions.checkState(this.plugin == null, "Plugin already initialized!");

        this.plugin = plugin;
        plugin.init(this.proxy, this.desc);
    }

    private void definePackageIfAbsent(String name) {
        if (getDefinedPackage(name) != null) {
            return;
        }

        try {
            if (this.manifest != null) {
                definePackage(name, this.manifest, this.jarUrl);
            } else {
                definePackage(name, null, null, null, null, null, null, null);
            }
        } catch (IllegalArgumentException e) {
            // Another thread may have defined the package in the meantime
            if (getDefinedPackage(name) == null) {
                throw e;
            }
        }
    }

    private static byte[] remap(String path, byte[] classBytes) {
        // A bundled copy of a mapped class has to keep the name it is loaded by
        if (MAPPINGS.containsKey(path.substring(0, path.length() - ".class".length()))) {
            return classBytes;
        }

        // Most classes don't reference any mapped classes, so avoid rewriting them
        String contents = new String(classBytes, StandardCharsets.ISO_8859_1);
        if (MAPPINGS.keySet().stream().noneMatch(contents::contains)) {
            return classBytes;
        }

        ClassReader reader = new ClassReader(classBytes);
        ClassWriter writer = new ClassWriter(reader, 0);
        reader.accept(new ClassRemapper(writer, REMAPPER), 0);
        return writer.toByteArray();
    }

    @Override
    public void close() throws IOException {
        try (this.jar) {
            super.close();
        }
    }
}
