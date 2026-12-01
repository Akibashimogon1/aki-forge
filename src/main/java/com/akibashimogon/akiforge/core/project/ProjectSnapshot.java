package com.akibashimogon.akiforge.core.project;

import cn.hutool.core.io.FileUtil;
import lombok.extern.slf4j.Slf4j;

import java.io.File;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 项目快照：写入前备份，构建失败时回滚。
 * <p>
 * 增量生成直接覆盖已有文件，一旦模型产出无法构建，页面会被写坏。这里在保存前把
 * 源码与产物复制到 {@code .aki-backup} 下，构建失败时整体还原，保证"改坏了能退回去"。
 * 只保留最近一份快照，避免磁盘无限增长。
 *
 * @author <a href="https://github.com/akiba-shimogon">akiba-shimogon</a>（2026 衍生改造，版权与授权见根目录 LICENSE）
 */
@Slf4j
public final class ProjectSnapshot {

    private static final String BACKUP_DIR = ".aki-backup";

    private static final DateTimeFormatter SNAPSHOT_TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    /**
     * 参与备份的文件与目录
     */
    private static final List<String> SNAPSHOT_ENTRIES = List.of(
            "src", "dist", "package.json", "index.html", "vite.config.js");

    private ProjectSnapshot() {
    }

    /**
     * 备份当前项目
     *
     * @param projectDir 项目目录
     * @return 快照目录绝对路径，没有可备份内容时返回 null
     */
    public static String snapshot(File projectDir) {
        if (projectDir == null || !projectDir.isDirectory()) {
            return null;
        }
        File backupRoot = new File(projectDir, BACKUP_DIR);
        try {
            // 只保留最近一份快照
            FileUtil.del(backupRoot);
            File snapshotDir = new File(backupRoot, "snapshot-" + LocalDateTime.now().format(SNAPSHOT_TIMESTAMP));
            boolean copied = false;
            for (String entry : SNAPSHOT_ENTRIES) {
                File source = new File(projectDir, entry);
                if (!source.exists()) {
                    continue;
                }
                File target = new File(snapshotDir, entry);
                if (source.isDirectory()) {
                    FileUtil.copyContent(source, target, true);
                } else {
                    FileUtil.mkdir(target.getParentFile());
                    FileUtil.copy(source, target, true);
                }
                copied = true;
            }
            if (!copied) {
                return null;
            }
            log.info("已备份项目快照: {}", snapshotDir.getAbsolutePath());
            return snapshotDir.getAbsolutePath();
        } catch (Exception e) {
            log.warn("备份项目快照失败，本次不做回滚保护: {}", projectDir.getAbsolutePath(), e);
            return null;
        }
    }

    /**
     * 从快照还原项目
     *
     * @param projectDir  项目目录
     * @param snapshotPath 快照目录
     * @return 是否还原成功
     */
    public static boolean restore(File projectDir, String snapshotPath) {
        if (projectDir == null || snapshotPath == null) {
            return false;
        }
        File snapshotDir = new File(snapshotPath);
        if (!snapshotDir.isDirectory()) {
            log.warn("快照目录不存在，无法回滚: {}", snapshotPath);
            return false;
        }
        try {
            for (String entry : SNAPSHOT_ENTRIES) {
                File target = new File(projectDir, entry);
                File source = new File(snapshotDir, entry);
                FileUtil.del(target);
                if (!source.exists()) {
                    continue;
                }
                if (source.isDirectory()) {
                    FileUtil.copyContent(source, target, true);
                } else {
                    FileUtil.copy(source, target, true);
                }
            }
            // 源码回到旧版本，依赖哈希也要一并失效，避免下次构建误跳过 npm install
            FileUtil.del(new File(projectDir, ".aki-install-hash"));
            log.info("已从快照回滚项目: {}", snapshotPath);
            return true;
        } catch (Exception e) {
            log.error("回滚项目失败: {}", snapshotPath, e);
            return false;
        }
    }
}
