package net.kdt.pojavlaunch.modloaders.modpacks.api;

import android.widget.Toast;

import com.kdt.mcgui.ProgressLayout;

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.lifecycle.ContextExecutor;
import net.kdt.pojavlaunch.instances.Instance;
import net.kdt.pojavlaunch.instances.Instances;
import net.kdt.pojavlaunch.modloaders.modpacks.api.modloader.LoaderInstaller;
import net.kdt.pojavlaunch.modloaders.modpacks.models.Constants;
import net.kdt.pojavlaunch.modloaders.modpacks.models.ModDetail;
import net.kdt.pojavlaunch.utils.DownloadUtils;
import net.kdt.pojavlaunch.utils.FileUtils;
import net.kdt.pojavlaunch.utils.HashUtils;
import net.kdt.pojavlaunch.progresskeeper.DownloaderProgressWrapper;

import java.io.File;
import java.io.IOException;

/**
 * Каталог модов Modrinth: ищем мод, выбираем версию — файл скачивается прямо в папку mods
 * выбранного профиля. Профиль не пересоздаётся, ничего не устанавливается — только сам мод.
 */
public class ModrinthModApi extends ModrinthApi {

    /** Скачивает мод во временный файл, проверяет SHA-1 и только потом кладёт в mods. */
    @Override
    public LoaderInstaller installModpack(ModDetail modDetail, int selectedVersion) throws IOException {
        if (modDetail == null || modDetail.versionUrls == null
                || selectedVersion < 0 || selectedVersion >= modDetail.versionUrls.length) {
            throw new IOException("No downloadable version selected");
        }
        String downloadUrl = modDetail.versionUrls[selectedVersion];
        if (downloadUrl == null || downloadUrl.isEmpty()) {
            throw new IOException("Mod version has no download url");
        }

        Instance instance = Instances.loadSelectedInstance();
        if (instance == null) throw new IOException("No selected profile");
        File modsDirectory = new File(instance.getGameDirectory(), "mods");
        FileUtils.ensureDirectory(modsDirectory);
        if (!modsDirectory.isDirectory() || !modsDirectory.canWrite()) {
            throw new IOException("Cannot write into mods directory: " + modsDirectory);
        }

        String fileName = null;
        if (modDetail.versionFileNames != null && selectedVersion < modDetail.versionFileNames.length) {
            fileName = modDetail.versionFileNames[selectedVersion];
        }
        if (fileName == null || fileName.trim().isEmpty()) {
            fileName = sanitizeFileName(modDetail.title);
        } else {
            fileName = sanitizeFileName(fileName);
        }
        if (!fileName.toLowerCase().endsWith(".jar") && fileName.lastIndexOf('.') < 0) {
            fileName += ".jar";
        }
        File targetFile = uniqueFile(modsDirectory, fileName);
        File tempFile = new File(targetFile.getAbsolutePath() + ".part");
        String expectedHash = modDetail.versionHashes != null
                && selectedVersion < modDetail.versionHashes.length
                ? modDetail.versionHashes[selectedVersion] : null;

        try {
            ProgressLayout.setProgress(ProgressLayout.INSTALL_MODPACK, 0,
                    R.string.modpack_download_downloading_metadata);
            DownloadUtils.downloadFileMonitored(downloadUrl, tempFile, new byte[65536],
                    new DownloaderProgressWrapper(R.string.modpack_download_downloading_metadata,
                            ProgressLayout.INSTALL_MODPACK));
            if (!tempFile.isFile() || tempFile.length() == 0) {
                throw new IOException("Downloaded mod is empty");
            }
            if (expectedHash != null && !HashUtils.compareSHA1(tempFile, expectedHash)) {
                throw new IOException("Mod SHA-1 does not match; download was not installed");
            }
            if (targetFile.exists() && !targetFile.delete()) {
                throw new IOException("Cannot replace existing mod file");
            }
            if (!tempFile.renameTo(targetFile)) {
                throw new IOException("Cannot move downloaded mod into mods directory");
            }
            ContextExecutor.executeActivity(activity -> Toast.makeText(activity,
                    R.string.modpack_install_toast_success, Toast.LENGTH_SHORT).show());
            return new InstalledModInstaller(targetFile);
        } catch (IOException e) {
            tempFile.delete();
            throw e;
        } catch (Throwable throwable) {
            tempFile.delete();
            throw new IOException("Mod download failed", throwable);
        } finally {
            tempFile.delete();
            ProgressLayout.clearProgress(ProgressLayout.INSTALL_MODPACK);
        }
    }

    @Override
    public LoaderInstaller installLocalModpack(String modpackName, File modpackFile, String icon) throws IOException {
        throw new IOException("Local modpack import is not supported by the mod catalogue");
    }

    private static String sanitizeFileName(String name) {
        if (name == null || name.trim().isEmpty()) return "mod";
        String cleaned = name.trim().replaceAll("[\\\\/:*?\"<>|]", "_");
        return cleaned.length() > 80 ? cleaned.substring(0, 80) : cleaned;
    }

    private static File uniqueFile(File directory, String fileName) {
        File candidate = new File(directory, fileName);
        if (!candidate.exists()) return candidate;
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        String extension = dot > 0 ? fileName.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            candidate = new File(directory, base + " (" + i + ")" + extension);
            if (!candidate.exists()) return candidate;
        }
        return new File(directory, base + "-" + System.currentTimeMillis() + extension);
    }

    /** Заглушка-установщик: сообщает, что мод уже на месте */
    private static class InstalledModInstaller implements LoaderInstaller {
        private final File mInstalledFile;

        InstalledModInstaller(File installedFile) {
            this.mInstalledFile = installedFile;
        }

        @Override
        public boolean requiresGuiInstallation() {
            return false;
        }

        @Override
        public net.kdt.pojavlaunch.instances.InstanceInstaller createInstaller() throws IOException {
            throw new IOException("Mod is already installed to " + mInstalledFile);
        }

        @Override
        public String installHeadlessly() throws IOException {
            return "Installed: " + mInstalledFile.getAbsolutePath();
        }
    }
}
