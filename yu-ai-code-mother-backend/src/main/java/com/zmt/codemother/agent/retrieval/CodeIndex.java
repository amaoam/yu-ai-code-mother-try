package com.zmt.codemother.agent.retrieval;

import com.zmt.codemother.agent.subagent.SubagentScope;
import com.zmt.codemother.workspace.WorkspaceRoot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 代码库三级索引：目录树、文件名、符号（类/函数/组件名）。
 * 不向量化；每次 snapshot 先扫描文件（路径+size+mtime）指纹，变化即重建；写入类工具成功后也会显式 invalidate。
 */
@Slf4j
@Component
public class CodeIndex {

    public static final Set<String> IGNORED_NAMES = Set.of(
            "node_modules", ".git", "dist", "build", ".DS_Store", ".env",
            "target", ".mvn", ".idea", ".vscode", "coverage");
    public static final Set<String> IGNORED_EXTENSIONS = Set.of(".log", ".tmp", ".cache", ".lock");
    private static final Set<String> BINARY_EXTENSIONS = Set.of(
            ".png", ".jpg", ".jpeg", ".gif", ".bmp", ".webp", ".ico", ".svg",
            ".pdf", ".zip", ".jar", ".war", ".class", ".exe", ".dll", ".so", ".dylib",
            ".mp3", ".mp4", ".wav", ".avi", ".mov", ".woff", ".woff2", ".ttf", ".otf", ".eot",
            ".xls", ".xlsx", ".doc", ".docx", ".ppt", ".pptx", ".bin", ".dat");
    private static final long MAX_INDEX_FILE_BYTES = 512 * 1024;
    private static final int MAX_INDEXED_FILES = 5000;
    private static final int MAX_SYMBOLS_PER_FILE = 300;
    private static final int MAX_CACHE_APPS = 32;

    private static final Pattern JAVA_TYPE = Pattern.compile("\\b(class|interface|enum|record)\\s+([A-Za-z_$][\\w$]*)");
    private static final Pattern JAVA_METHOD = Pattern.compile(
            "^\\s*(?:(?:public|protected|private|static|final|synchronized|abstract|native|default)\\s+)+(?:<[^>]+>\\s+)?(?:[\\w$<>\\[\\],.?]+\\s+)+([A-Za-z_$][\\w$]*)\\s*\\(");
    private static final Pattern JS_FUNCTION = Pattern.compile("\\bfunction\\s+([A-Za-z_$][\\w$]*)\\s*\\(");
    private static final Pattern JS_CLASS = Pattern.compile("\\bclass\\s+([A-Za-z_$][\\w$]*)");
    private static final Pattern JS_VAR_FUNCTION = Pattern.compile(
            "^\\s*(?:export\\s+)?(?:const|let|var)\\s+([A-Za-z_$][\\w$]*)\\s*=\\s*(?:async\\s+)?(?:function\\b|\\([^)]*\\)\\s*=>|[A-Za-z_$][\\w$]*\\s*=>)");
    private static final Pattern JS_COMPONENT = Pattern.compile(
            "^\\s*(?:export\\s+)?(?:const|let|var)\\s+([A-Za-z_$][\\w$]*)\\s*=\\s*defineComponent\\s*\\(");
    private static final Pattern PY_CLASS = Pattern.compile("^\\s*class\\s+([A-Za-z_]\\w*)");
    private static final Pattern PY_DEF = Pattern.compile("^\\s*(?:async\\s+)?def\\s+([A-Za-z_]\\w*)");

    private final WorkspaceRoot workspaceRoot;
    /**
     * key 为 app:<appId>（主项目）或 sub:<appId>:<subRunId>（子代理隔离副本）
     */
    private final Map<String, CachedIndex> cache = new ConcurrentHashMap<>();

    public CodeIndex(WorkspaceRoot workspaceRoot) {
        this.workspaceRoot = workspaceRoot;
    }

    public record Symbol(String name, String kind, int line) {
    }

    public record IndexedFile(String path, String name, long size, int lineCount, List<Symbol> symbols) {
    }

    public record IndexSnapshot(long appId, List<String> directories, List<IndexedFile> files) {
        public List<String> filePaths() {
            return files.stream().map(IndexedFile::path).toList();
        }
    }

    public record SymbolHit(String path, Symbol symbol) {
    }

    private record FileStamp(long size, long mtimeMillis) {
    }

    private record CachedIndex(Map<String, FileStamp> fingerprint, IndexSnapshot snapshot) {
    }

    public IndexSnapshot snapshot(long appId) {
        SubagentScope scope = SubagentScope.current();
        String key;
        Path root;
        if (scope != null && scope.getAppId() == appId) {
            key = "sub:" + appId + ":" + scope.getSubRunId();
            root = scope.getStagingRoot();
        } else {
            key = "app:" + appId;
            root = workspaceRoot.vueProjectDir(appId);
        }
        Map<String, FileStamp> fingerprint = scanFingerprint(root);
        CachedIndex cached = cache.get(key);
        if (cached != null && cached.fingerprint().equals(fingerprint)) {
            return cached.snapshot();
        }
        IndexSnapshot snapshot = buildSnapshot(appId, root, fingerprint);
        if (cache.size() >= MAX_CACHE_APPS && !cache.containsKey(key)) {
            Iterator<String> it = cache.keySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            }
        }
        cache.put(key, new CachedIndex(fingerprint, snapshot));
        return snapshot;
    }

    public void invalidate(long appId) {
        cache.keySet().removeIf(k -> k.equals("app:" + appId) || k.startsWith("sub:" + appId + ":"));
    }

    public List<SymbolHit> findSymbols(long appId, String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        String lower = query.trim().toLowerCase(Locale.ROOT);
        List<SymbolHit> hits = new ArrayList<>();
        for (IndexedFile file : snapshot(appId).files()) {
            for (Symbol symbol : file.symbols()) {
                if (symbol.name().toLowerCase(Locale.ROOT).contains(lower)) {
                    hits.add(new SymbolHit(file.path(), symbol));
                }
            }
        }
        return hits;
    }

    public static boolean underPrefix(String relativePath, String prefix) {
        if (prefix == null || prefix.isEmpty()) {
            return true;
        }
        return relativePath.equals(prefix) || relativePath.startsWith(prefix + "/");
    }

    public static boolean isIgnoredFile(String name) {
        if (name == null || name.isEmpty()) {
            return true;
        }
        if (IGNORED_NAMES.contains(name)) {
            return true;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        for (String ext : IGNORED_EXTENSIONS) {
            if (lower.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isTextFile(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        String ext = extension(name);
        if (ext.isEmpty()) {
            return true;
        }
        return !BINARY_EXTENSIONS.contains(ext);
    }

    private static String extension(String name) {
        int idx = name.lastIndexOf('.');
        return idx < 0 ? "" : name.substring(idx).toLowerCase(Locale.ROOT);
    }

    private Map<String, FileStamp> scanFingerprint(Path root) {
        Map<String, FileStamp> stamps = new TreeMap<>();
        if (!Files.isDirectory(root)) {
            return stamps;
        }
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (!dir.equals(root) && IGNORED_NAMES.contains(dir.getFileName().toString())) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (!attrs.isRegularFile()) {
                        return FileVisitResult.CONTINUE;
                    }
                    String name = file.getFileName().toString();
                    if (isIgnoredFile(name)) {
                        return FileVisitResult.CONTINUE;
                    }
                    String rel = root.relativize(file).toString().replace('\\', '/');
                    stamps.put(rel, new FileStamp(attrs.size(), attrs.lastModifiedTime().toMillis()));
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            log.warn("扫描项目目录失败 root={}：{}", root, e.getMessage());
        }
        if (stamps.size() <= MAX_INDEXED_FILES) {
            return stamps;
        }
        Map<String, FileStamp> limited = new TreeMap<>();
        for (Map.Entry<String, FileStamp> entry : stamps.entrySet()) {
            if (limited.size() >= MAX_INDEXED_FILES) {
                break;
            }
            limited.put(entry.getKey(), entry.getValue());
        }
        return limited;
    }

    private IndexSnapshot buildSnapshot(long appId, Path root, Map<String, FileStamp> fingerprint) {
        Set<String> directories = new TreeSet<>();
        List<IndexedFile> files = new ArrayList<>();
        for (Map.Entry<String, FileStamp> entry : fingerprint.entrySet()) {
            String rel = entry.getKey();
            addParentDirs(rel, directories);
            String name = rel.substring(rel.lastIndexOf('/') + 1);
            long size = entry.getValue().size();
            int lineCount = 0;
            List<Symbol> symbols = List.of();
            if (isTextFile(name) && size <= MAX_INDEX_FILE_BYTES) {
                try {
                    String content = Files.readString(root.resolve(rel), StandardCharsets.UTF_8);
                    String[] lines = splitLines(content);
                    lineCount = lines.length;
                    symbols = extractSymbols(rel, lines);
                } catch (Exception e) {
                    log.debug("索引文件失败 path={}：{}", rel, e.getMessage());
                }
            }
            files.add(new IndexedFile(rel, name, size, lineCount, symbols));
        }
        return new IndexSnapshot(appId, List.copyOf(directories), List.copyOf(files));
    }

    private static void addParentDirs(String rel, Set<String> directories) {
        int idx = rel.lastIndexOf('/');
        while (idx > 0) {
            directories.add(rel.substring(0, idx));
            idx = rel.lastIndexOf('/', idx - 1);
        }
    }

    private static List<Symbol> extractSymbols(String path, String[] lines) {
        String lowerPath = path.toLowerCase(Locale.ROOT);
        String ext = extension(lowerPath);
        boolean java = ".java".equals(ext);
        boolean js = Set.of(".js", ".jsx", ".mjs", ".cjs", ".ts", ".tsx").contains(ext);
        boolean vue = ".vue".equals(ext);
        boolean py = ".py".equals(ext);
        if (!java && !js && !vue && !py) {
            return List.of();
        }
        List<Symbol> symbols = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (vue) {
            String name = baseName(path);
            if (!name.isEmpty()) {
                addSymbol(symbols, seen, name, "component", 1);
            }
        }
        for (int i = 0; i < lines.length && symbols.size() < MAX_SYMBOLS_PER_FILE; i++) {
            String line = lines[i];
            if (java) {
                Matcher type = JAVA_TYPE.matcher(line);
                if (type.find()) {
                    addSymbol(symbols, seen, type.group(2), type.group(1), i + 1);
                }
                Matcher method = JAVA_METHOD.matcher(line);
                if (method.find()) {
                    addSymbol(symbols, seen, method.group(1), "function", i + 1);
                }
            }
            if (js || vue) {
                Matcher fn = JS_FUNCTION.matcher(line);
                if (fn.find()) {
                    addSymbol(symbols, seen, fn.group(1), "function", i + 1);
                }
                Matcher cls = JS_CLASS.matcher(line);
                if (cls.find()) {
                    addSymbol(symbols, seen, cls.group(1), "class", i + 1);
                }
                Matcher varFn = JS_VAR_FUNCTION.matcher(line);
                if (varFn.find()) {
                    addSymbol(symbols, seen, varFn.group(1), "function", i + 1);
                }
                Matcher comp = JS_COMPONENT.matcher(line);
                if (comp.find()) {
                    addSymbol(symbols, seen, comp.group(1), "component", i + 1);
                }
            }
            if (py) {
                Matcher cls = PY_CLASS.matcher(line);
                if (cls.find()) {
                    addSymbol(symbols, seen, cls.group(1), "class", i + 1);
                }
                Matcher def = PY_DEF.matcher(line);
                if (def.find()) {
                    addSymbol(symbols, seen, def.group(1), "function", i + 1);
                }
            }
        }
        return symbols;
    }

    private static void addSymbol(List<Symbol> symbols, Set<String> seen, String name, String kind, int line) {
        if (name == null || name.isEmpty() || symbols.size() >= MAX_SYMBOLS_PER_FILE) {
            return;
        }
        if (seen.add(kind + ":" + name)) {
            symbols.add(new Symbol(name, kind, line));
        }
    }

    private static String baseName(String path) {
        String name = path.substring(path.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    static String[] splitLines(String content) {
        if (content == null || content.isEmpty()) {
            return new String[0];
        }
        String normalized = content.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);
        int len = lines.length;
        if (len > 0 && lines[len - 1].isEmpty()) {
            len--;
        }
        return len == lines.length ? lines : Arrays.copyOf(lines, len);
    }
}