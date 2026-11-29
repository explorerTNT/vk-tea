package com.vktea.audio;

import android.content.Context;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;

import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;

/** Deletes only one account directory without following links outside the private cache. */
final class AudioCacheTreeCleaner {
    private static final int FLAGS = OsConstants.O_RDONLY | OsConstants.O_NOFOLLOW
            | OsConstants.O_NONBLOCK | (Build.VERSION.SDK_INT >= 27 ? OsConstants.O_CLOEXEC : 0);
    private AudioCacheTreeCleaner() { }

    /** Removes a single direct account child without following any symlink in its ancestors. */
    static boolean deleteChild(File file) {
        return childOperation(file, true);
    }

    static boolean validateChild(File file) {
        return childOperation(file, false);
    }

    private static boolean childOperation(File file, boolean remove) {
        File account = file.getParentFile();
        File root = account == null ? null : account.getParentFile();
        File base = root == null ? null : root.getParentFile();
        String name = file.getName();
        if (base == null || !"offline_audio".equals(root.getName()) || !account.getName().matches("[0-9a-f]{64}")
                || name.isEmpty() || name.equals(".") || name.equals("..") || name.indexOf('/') >= 0) return false;
        FileDescriptor baseFd = null, rootFd = null, accountFd = null;
        try {
            baseFd = Os.open(base.getAbsolutePath(), FLAGS, 0);
            if (!OsConstants.S_ISDIR(Os.fstat(baseFd).st_mode)) return false;
            try (ParcelFileDescriptor baseHandle = ParcelFileDescriptor.dup(baseFd)) {
                rootFd = Os.open("/proc/self/fd/" + baseHandle.getFd() + "/offline_audio", FLAGS, 0);
                StructStat rootStat = Os.fstat(rootFd);
                if (!OsConstants.S_ISDIR(rootStat.st_mode)) return false;
                try (ParcelFileDescriptor rootHandle = ParcelFileDescriptor.dup(rootFd)) {
                    accountFd = Os.open("/proc/self/fd/" + rootHandle.getFd() + "/" + account.getName(), FLAGS, 0);
                    StructStat accountStat = Os.fstat(accountFd);
                    if (!OsConstants.S_ISDIR(accountStat.st_mode) || accountStat.st_dev != rootStat.st_dev) return false;
                    try (ParcelFileDescriptor handle = ParcelFileDescriptor.dup(accountFd)) {
                        String path = "/proc/self/fd/" + handle.getFd() + "/" + name;
                        return remove ? deleteNode(path, rootStat.st_dev, 0, new int[]{100_000})
                                : validateNode(path, rootStat.st_dev, 0, new int[]{100_000});
                    }
                }
            }
        } catch (ErrnoException e) { return e.errno == OsConstants.ENOENT; }
        catch (IOException | SecurityException ignored) { return false; }
        finally { close(accountFd); close(rootFd); close(baseFd); }
    }

    private static boolean validateNode(String path, long device, int depth, int[] budget)
            throws ErrnoException, IOException {
        if (depth > 32 || --budget[0] < 0) return false;
        StructStat stat;
        try { stat = Os.lstat(path); }
        catch (ErrnoException e) { if (e.errno == OsConstants.ENOENT) return true; throw e; }
        if (stat.st_dev != device) return false;
        if (OsConstants.S_ISREG(stat.st_mode)) return true;
        if (!OsConstants.S_ISDIR(stat.st_mode)) return false;
        FileDescriptor sub = Os.open(path, FLAGS, 0);
        try {
            StructStat actual = Os.fstat(sub);
            if (!OsConstants.S_ISDIR(actual.st_mode) || actual.st_dev != device || actual.st_ino != stat.st_ino) return false;
            try (ParcelFileDescriptor handle = ParcelFileDescriptor.dup(sub)) {
                String base = "/proc/self/fd/" + handle.getFd();
                String[] names = new File(base).list();
                if (names == null) return false;
                for (String name : names) {
                    if (name.equals(".") || name.equals("..") || name.indexOf('/') >= 0
                            || !validateNode(base + "/" + name, device, depth + 1, budget)) return false;
                }
            }
            return true;
        } finally { close(sub); }
    }

    static boolean deleteAccount(Context context, String hash) {
        if (hash == null || !hash.matches("[0-9a-f]{64}")) return false;
        FileDescriptor base = null, root = null, account = null;
        try {
            base = Os.open(context.getNoBackupFilesDir().getAbsolutePath(), FLAGS, 0);
            if (!OsConstants.S_ISDIR(Os.fstat(base).st_mode)) return false;
            try (ParcelFileDescriptor baseHandle = ParcelFileDescriptor.dup(base)) {
                String rootPath = "/proc/self/fd/" + baseHandle.getFd() + "/offline_audio";
                try { root = Os.open(rootPath, FLAGS, 0); }
                catch (ErrnoException e) { return e.errno == OsConstants.ENOENT; }
                StructStat rootStat = Os.fstat(root);
                if (!OsConstants.S_ISDIR(rootStat.st_mode)) return false;
                try (ParcelFileDescriptor rootHandle = ParcelFileDescriptor.dup(root)) {
                    String accountPath = "/proc/self/fd/" + rootHandle.getFd() + "/" + hash;
                    try { account = Os.open(accountPath, FLAGS, 0); }
                    catch (ErrnoException e) { return e.errno == OsConstants.ENOENT; }
                    StructStat stat = Os.fstat(account);
                    if (!OsConstants.S_ISDIR(stat.st_mode) || stat.st_dev != rootStat.st_dev) return false;
                    if (!deleteChildren(account, rootStat.st_dev, 0, new int[]{100_000})) return false;
                    StructStat beforeRemove = Os.lstat(accountPath);
                    if (beforeRemove.st_dev != stat.st_dev || beforeRemove.st_ino != stat.st_ino) return false;
                    Os.remove(accountPath);
                    return true;
                }
            }
        } catch (ErrnoException | IOException | SecurityException ignored) {
            return false;
        } finally {
            close(account); close(root); close(base);
        }
    }

    private static boolean deleteChildren(FileDescriptor dir, long device, int depth, int[] budget)
            throws ErrnoException, IOException {
        if (depth > 32 || --budget[0] < 0) return false;
        try (ParcelFileDescriptor copy = ParcelFileDescriptor.dup(dir)) {
            String dirPath = "/proc/self/fd/" + copy.getFd();
            String[] names = new File(dirPath).list();
            if (names == null) return false;
            for (String name : names) {
                if (--budget[0] < 0 || name.equals(".") || name.equals("..") || name.indexOf('/') >= 0) return false;
                String path = dirPath + "/" + name;
                if (!deleteNode(path, device, depth + 1, budget)) return false;
            }
        }
        return true;
    }

    private static boolean deleteNode(String path, long device, int depth, int[] budget)
            throws ErrnoException, IOException {
        if (depth > 32 || --budget[0] < 0) return false;
        StructStat stat;
        try { stat = Os.lstat(path); }
        catch (ErrnoException e) { if (e.errno == OsConstants.ENOENT) return true; throw e; }
        if (stat.st_dev != device) return false;
        if (OsConstants.S_ISDIR(stat.st_mode)) {
            FileDescriptor sub = Os.open(path, FLAGS, 0);
            try {
                StructStat actual = Os.fstat(sub);
                if (!OsConstants.S_ISDIR(actual.st_mode) || actual.st_dev != device || actual.st_ino != stat.st_ino
                        || !deleteChildren(sub, device, depth + 1, budget)) return false;
                StructStat beforeRemove = Os.lstat(path);
                if (beforeRemove.st_dev != actual.st_dev || beforeRemove.st_ino != actual.st_ino) return false;
            } finally { close(sub); }
        } else if (!OsConstants.S_ISREG(stat.st_mode)) return false;
        Os.remove(path);
        return true;
    }

    private static void close(FileDescriptor fd) {
        if (fd != null) try { Os.close(fd); } catch (ErrnoException ignored) { }
    }
}
