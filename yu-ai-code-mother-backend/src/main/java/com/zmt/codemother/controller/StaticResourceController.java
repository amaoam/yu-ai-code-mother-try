package com.zmt.codemother.controller;

import com.zmt.codemother.core.build.BuildResult;
import com.zmt.codemother.core.build.BuildRunner;
import com.zmt.codemother.core.delivery.DeploymentService;
import com.zmt.codemother.core.delivery.DeploymentVersion;
import com.zmt.codemother.model.enums.CodeGenTypeEnum;
import com.zmt.codemother.workspace.WorkspaceRoot;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.util.UriUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 静态资源网关：
 * <ul>
 *   <li>{@code /static/{deployKey}/**}：线上部署版本，按 deployKey → appId → current 指针解析目录；</li>
 *   <li>{@code /static/preview/{codeGenType}_{appId}/**}：生成期预览，Vue 读取最近一次成功构建的 dist。</li>
 * </ul>
 * 所有请求都经过 WorkspaceRoot 的路径越界校验、扩展名白名单与真实路径（符号链接）校验。
 */
@RestController
@RequestMapping("/static")
public class StaticResourceController {

    /** 允许对外提供的静态资源扩展名白名单（小写） */
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            "html", "htm", "css", "js", "mjs", "cjs", "json", "map", "svg",
            "png", "jpg", "jpeg", "gif", "webp", "ico",
            "woff", "woff2", "ttf", "otf", "eot",
            "txt", "xml", "wasm", "mp3", "mp4", "webm"
    );

    /** 预览 projectKey 格式：{codeGenType}_{appId} */
    private static final Pattern PREVIEW_KEY_PATTERN = Pattern.compile("^([a-z0-9_]+)_(\\d+)$");

    private final DeploymentService deploymentService;

    private final WorkspaceRoot workspaceRoot;

    private final BuildRunner buildRunner;

    public StaticResourceController(DeploymentService deploymentService, WorkspaceRoot workspaceRoot, BuildRunner buildRunner) {
        this.deploymentService = deploymentService;
        this.workspaceRoot = workspaceRoot;
        this.buildRunner = buildRunner;
    }

    /**
     * 生成期预览：读取源码目录（HTML / MULTI_FILE）或最近一次成功构建的 dist（Vue）。
     */
    @GetMapping("/preview/{projectKey}/**")
    public ResponseEntity<Resource> servePreview(@PathVariable String projectKey, HttpServletRequest request) {
        return serve(projectKey, request, true);
    }

    /**
     * 线上部署版本访问入口。
     */
    @GetMapping("/{deployKey}/**")
    public ResponseEntity<Resource> serveDeployed(@PathVariable String deployKey, HttpServletRequest request) {
        return serve(deployKey, request, false);
    }

    private ResponseEntity<Resource> serve(String key, HttpServletRequest request, boolean preview) {
        String mapping = (String) request.getAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE);
        String prefix = preview ? "/static/preview/" + key : "/static/" + key;
        if (mapping == null || !mapping.startsWith(prefix)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        String rawPath = mapping.substring(prefix.length());
        // 访问目录未带斜杠时重定向补斜杠，保证相对资源路径正确
        if (rawPath.isEmpty()) {
            String query = request.getQueryString();
            String location = request.getRequestURI() + "/" + (query == null ? "" : "?" + query);
            return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY).header(HttpHeaders.LOCATION, location).build();
        }
        String decodedPath;
        try {
            decodedPath = UriUtils.decode(rawPath, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        // 明确拒绝反斜杠、NUL 与任何 .. 路径段（在归一化之前检查，避免绕过）
        if (decodedPath.indexOf('\\') >= 0 || decodedPath.indexOf('\0') >= 0) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        for (String segment : decodedPath.split("/")) {
            if ("..".equals(segment)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            }
        }
        if ("/".equals(decodedPath)) {
            decodedPath = "/index.html";
        }
        String relativePath = decodedPath.startsWith("/") ? decodedPath.substring(1) : decodedPath;
        if (relativePath.isEmpty()) {
            relativePath = "index.html";
        }
        // 扩展名白名单
        String extension = extensionOf(relativePath);
        if (!ALLOWED_EXTENSIONS.contains(extension)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        // 解析资源根目录
        Path root = preview ? resolvePreviewRoot(key) : resolveDeployedRoot(key);
        if (root == null || !Files.isDirectory(root)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        // 统一路径越界校验（WorkspaceRoot：绝对路径 / .. / 子代理范围）
        Path file;
        try {
            file = workspaceRoot.resolveInsideProject(root, relativePath);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        if (!Files.isRegularFile(file)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        // 符号链接校验：真实路径必须仍位于资源根目录内
        try {
            Path realRoot = root.toRealPath();
            Path realFile = file.toRealPath();
            if (!realFile.startsWith(realRoot)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            }
        } catch (IOException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, contentType(extension))
                .body(new FileSystemResource(file));
    }

    /**
     * 线上部署：deployKey → appId → current 版本产物目录
     */
    private Path resolveDeployedRoot(String deployKey) {
        Long appId = deploymentService.resolveAppIdByKey(deployKey);
        if (appId == null) {
            return null;
        }
        DeploymentVersion current = deploymentService.current(appId);
        if (current == null) {
            return null;
        }
        return deploymentService.filesDir(appId, current.getVersion());
    }

    /**
     * 生成期预览：Vue 读取最近一次构建记录里的 dist（最近一次失败时返回 404），其余类型读取源码目录
     */
    private Path resolvePreviewRoot(String projectKey) {
        Matcher matcher = PREVIEW_KEY_PATTERN.matcher(projectKey);
        if (!matcher.matches()) {
            return null;
        }
        String codeGenType = matcher.group(1);
        long appId;
        try {
            appId = Long.parseLong(matcher.group(2));
        } catch (NumberFormatException e) {
            return null;
        }
        if (CodeGenTypeEnum.getEnumByValue(codeGenType) == null) {
            return null;
        }
        if (CodeGenTypeEnum.VUE_PROJECT.getValue().equals(codeGenType)) {
            BuildResult lastBuild = buildRunner.lastBuild(appId);
            if (lastBuild == null || !lastBuild.success() || lastBuild.getDistDir() == null) {
                return null;
            }
            return Paths.get(lastBuild.getDistDir());
        }
        return workspaceRoot.appProjectDir(appId, codeGenType);
    }

    private static String extensionOf(String path) {
        int slash = path.lastIndexOf('/');
        int dot = path.lastIndexOf('.');
        if (dot <= slash + 1 || dot == path.length() - 1) {
            return "";
        }
        return path.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String contentType(String extension) {
        return switch (extension) {
            case "html", "htm" -> "text/html; charset=UTF-8";
            case "css" -> "text/css; charset=UTF-8";
            case "js", "mjs", "cjs" -> "application/javascript; charset=UTF-8";
            case "json", "map" -> "application/json; charset=UTF-8";
            case "svg" -> "image/svg+xml";
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "gif" -> "image/gif";
            case "webp" -> "image/webp";
            case "ico" -> "image/x-icon";
            case "woff" -> "font/woff";
            case "woff2" -> "font/woff2";
            case "ttf" -> "font/ttf";
            case "otf" -> "font/otf";
            case "eot" -> "application/vnd.ms-fontobject";
            case "txt" -> "text/plain; charset=UTF-8";
            case "xml" -> "application/xml; charset=UTF-8";
            case "wasm" -> "application/wasm";
            case "mp3" -> "audio/mpeg";
            case "mp4" -> "video/mp4";
            case "webm" -> "video/webm";
            default -> "application/octet-stream";
        };
    }
}
