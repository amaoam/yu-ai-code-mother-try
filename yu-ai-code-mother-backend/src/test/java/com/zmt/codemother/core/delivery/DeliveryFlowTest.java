package com.zmt.codemother.core.delivery;

import com.zmt.codemother.core.build.BuildResult;
import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.workspace.SourceRevision;
import com.zmt.codemother.workspace.WorkspaceRoot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 交付链路单测：不可变产物、多版本发布与回滚、构建失败不动 current、ZIP 与线上产物逐字节一致。
 */
class DeliveryFlowTest {

    @TempDir
    Path tempDir;

    private WorkspaceRoot workspaceRoot;
    private ArtifactStore artifactStore;
    private DeploymentService deploymentService;
    private ZipPackager zipPackager;

    @BeforeEach
    void setUp() {
        workspaceRoot = new WorkspaceRoot(tempDir.resolve("projects"), tempDir.resolve("internal"));
        artifactStore = new ArtifactStore(workspaceRoot);
        deploymentService = new DeploymentService(workspaceRoot, artifactStore);
        zipPackager = new ZipPackager(deploymentService, artifactStore);
    }

    private Path writeSource(String name, String indexContent, String jsContent) throws IOException {
        Path dir = tempDir.resolve(name);
        Files.createDirectories(dir.resolve("assets"));
        Files.writeString(dir.resolve("index.html"), indexContent, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("assets/app.js"), jsContent, StandardCharsets.UTF_8);
        return dir;
    }

    @Test
    void deployKeepsHistoryRollsBackAndFailsafeOnFailedBuild() throws Exception {
        long appId = 11L;
        String deployKey = "abc123";
        Path source1 = writeSource("src-v1", "<h1>v1</h1>", "console.log(\"v1\")");
        ArtifactManifest manifest1 = artifactStore.storeDirectory(appId, source1, null);
        assertEquals(2, manifest1.getFileCount());
        assertEquals(SourceRevision.compute(source1), manifest1.getRevisionHash());
        // 产物不可变：再改源码不影响已存储产物
        Files.writeString(source1.resolve("index.html"), "<h1>changed-after-store</h1>", StandardCharsets.UTF_8);
        ArtifactManifest reread = artifactStore.find(appId, manifest1.getArtifactId());
        assertEquals(manifest1.getTreeHash(), reread.getTreeHash());
        assertEquals("<h1>v1</h1>", Files.readString(
                artifactStore.filesDir(appId, manifest1.getArtifactId()).resolve("index.html"), StandardCharsets.UTF_8));
        DeploymentVersion v1 = deploymentService.deploy(appId, manifest1.getArtifactId(), deployKey);
        assertEquals("v1", v1.getVersion());
        assertEquals("v1", deploymentService.current(appId).getVersion());
        assertEquals("v1", deploymentService.currentByKey(deployKey).getVersion());
        // 构建失败 / 产物缺失时拒绝发布，current 指针不能移动
        BuildResult failedBuild = BuildResult.builder().appId(appId).status(BuildResult.STATUS_FAILED)
                .reason("命令 npm run build 退出码 1").build();
        assertThrows(BusinessException.class, () -> artifactStore.store(appId, failedBuild));
        assertThrows(BusinessException.class, () -> deploymentService.deploy(appId, "art_000000000000000000000000", deployKey));
        assertEquals("v1", deploymentService.current(appId).getVersion());
        // 发布第二版
        Path source2 = writeSource("src-v2", "<h1>v2</h1>", "console.log(\"v2\")");
        ArtifactManifest manifest2 = artifactStore.storeDirectory(appId, source2, null);
        DeploymentVersion v2 = deploymentService.deploy(appId, manifest2.getArtifactId(), deployKey);
        assertEquals("v2", v2.getVersion());
        assertEquals("v2", deploymentService.current(appId).getVersion());
        assertEquals("<h1>v2</h1>", Files.readString(deploymentService.filesDir(appId, "v2").resolve("index.html"), StandardCharsets.UTF_8));
        // 回滚只切换 current 指针，历史版本文件保留
        DeploymentVersion rolledBack = deploymentService.rollback(appId, "v1");
        assertEquals("v1", rolledBack.getVersion());
        assertEquals("v1", deploymentService.current(appId).getVersion());
        assertEquals("v1", deploymentService.currentByKey(deployKey).getVersion());
        assertEquals("<h1>v1</h1>", Files.readString(deploymentService.filesDir(appId, "v1").resolve("index.html"), StandardCharsets.UTF_8));
        assertEquals("<h1>v2</h1>", Files.readString(deploymentService.filesDir(appId, "v2").resolve("index.html"), StandardCharsets.UTF_8));
        assertEquals(List.of("v1", "v2"), deploymentService.versions(appId).stream().map(DeploymentVersion::getVersion).toList());
        // 非法回滚目标不会改变 current
        assertThrows(BusinessException.class, () -> deploymentService.rollback(appId, "v9"));
        assertEquals("v1", deploymentService.current(appId).getVersion());
    }

    @Test
    void zipMatchesOnlineDeploymentByteForByte() throws Exception {
        long appId = 12L;
        String deployKey = "zip123";
        Path source1 = writeSource("zip-v1", "<h1>zip</h1>", "console.log(\"zip\")");
        ArtifactManifest manifest1 = artifactStore.storeDirectory(appId, source1, null);
        deploymentService.deploy(appId, manifest1.getArtifactId(), deployKey);
        DeploymentVersion current = deploymentService.current(appId);
        // 切换到 v2 再回滚，验证下载的是当前线上版本（v1）的产物
        Path source2 = writeSource("zip-v2", "<h1>zip-v2</h1>", "console.log(\"zip-v2\")");
        ArtifactManifest manifest2 = artifactStore.storeDirectory(appId, source2, null);
        deploymentService.deploy(appId, manifest2.getArtifactId(), deployKey);
        deploymentService.rollback(appId, "v1");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ZipPackager.ZipInfo info = zipPackager.writeCurrentDeploymentZip(appId, out);
        assertEquals(manifest1.getTreeHash(), info.treeHash());
        assertEquals(manifest1.getRevisionHash(), info.revisionHash());
        assertEquals(2, info.fileCount());
        Path zipFile = tempDir.resolve("deployed.zip");
        Files.write(zipFile, out.toByteArray());
        Path extract = tempDir.resolve("extract");
        List<String> entryNames = new ArrayList<>();
        try (ZipFile zip = new ZipFile(zipFile.toFile(), StandardCharsets.UTF_8)) {
            assertNotNull(zip.getComment());
            assertTrue(zip.getComment().contains("source_revision=" + manifest1.getRevisionHash()), zip.getComment());
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }
                entryNames.add(entry.getName());
                Path target = extract.resolve(entry.getName()).normalize();
                assertTrue(target.startsWith(extract), "ZIP 内不得包含越界路径");
                Files.createDirectories(target.getParent());
                try (InputStream in = zip.getInputStream(entry)) {
                    Files.write(target, in.readAllBytes());
                }
            }
        }
        assertEquals(List.of("assets/app.js", "index.html"), entryNames.stream().sorted().toList());
        // 解压后的目录树哈希 = 线上部署版本 manifest 的 treeHash
        assertEquals(current.getTreeHash(), SourceRevision.computeFilesHash(extract));
        assertEquals(manifest1.getTreeHash(), SourceRevision.computeFilesHash(extract));
        // 每个文件与线上部署目录逐字节一致
        Path online = deploymentService.filesDir(appId, current.getVersion());
        assertEquals(SourceRevision.sha256Hex(Files.readAllBytes(online.resolve("index.html"))),
                SourceRevision.sha256Hex(Files.readAllBytes(extract.resolve("index.html"))));
        assertEquals(SourceRevision.sha256Hex(Files.readAllBytes(online.resolve("assets/app.js"))),
                SourceRevision.sha256Hex(Files.readAllBytes(extract.resolve("assets/app.js"))));
    }

    @Test
    void currentByKeyRejectsUnknownKey() {
        assertNull(deploymentService.currentByKey("nope000"));
        assertNull(deploymentService.resolveAppIdByKey("../evil"));
    }
}
