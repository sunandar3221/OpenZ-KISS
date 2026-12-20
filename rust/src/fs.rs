use crate::format::ArchiveFormat;
use serde::Serialize;
use std::fs;
use std::io::{Read, Write};
use std::path::{Component, Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::UNIX_EPOCH;

#[derive(Debug, Clone, Serialize)]
pub struct FsEntry {
    pub name: String,
    pub path: String,
    pub is_dir: bool,
    pub size: u64,
    pub modified_ms: i64,
    pub archive_format: Option<String>,
}

pub fn list_dir(path: &Path, show_hidden: bool) -> Result<Vec<FsEntry>, String> {
    let read_dir = fs::read_dir(path).map_err(|e| format!("Cannot read {}: {}", path.display(), e))?;
    let mut entries = Vec::new();
    for item in read_dir {
        let entry = match item {
            Ok(e) => e,
            Err(_) => continue,
        };
        let name = entry.file_name().to_string_lossy().to_string();
        if !show_hidden && name.starts_with('.') {
            continue;
        }
        let full_path = entry.path();
        let meta = match entry.metadata() {
            Ok(m) => m,
            Err(_) => continue,
        };
        let is_dir = meta.is_dir();
        let size = if is_dir { 0 } else { meta.len() };
        let modified_ms = meta
            .modified()
            .ok()
            .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
            .map(|d| d.as_millis() as i64)
            .unwrap_or(0);
        let archive_format = if is_dir {
            None
        } else {
            ArchiveFormat::detect_by_name(&name).map(|f| f.as_code().to_string())
        };
        entries.push(FsEntry {
            name,
            path: full_path.to_string_lossy().to_string(),
            is_dir,
            size,
            modified_ms,
            archive_format,
        });
    }
    Ok(entries)
}

pub fn mkdir(path: &Path) -> Result<(), String> {
    fs::create_dir_all(path).map_err(|e| format!("Cannot create {}: {}", path.display(), e))
}

pub fn rename(src: &Path, dst: &Path) -> Result<(), String> {
    if dst.exists() {
        return Err(format!("Target already exists: {}", dst.display()));
    }
    fs::rename(src, dst).map_err(|e| format!("Cannot rename {}: {}", src.display(), e))
}

pub fn delete_paths(paths: &[PathBuf], cancel: &AtomicBool) -> Result<(), String> {
    for p in paths {
        if cancel.load(Ordering::Relaxed) {
            return Err("Operation cancelled".to_string());
        }
        if !p.exists() && !p.is_symlink() {
            continue;
        }
        if p.is_dir() && !p.is_symlink() {
            fs::remove_dir_all(p)
                .map_err(|e| format!("Cannot delete {}: {}", p.display(), e))?;
        } else {
            fs::remove_file(p).map_err(|e| format!("Cannot delete {}: {}", p.display(), e))?;
        }
    }
    Ok(())
}

fn unique_dest(dest_dir: &Path, name: &str) -> PathBuf {
    let candidate = dest_dir.join(name);
    if !candidate.exists() {
        return candidate;
    }
    let path = Path::new(name);
    let stem = path.file_stem().and_then(|s| s.to_str()).unwrap_or(name);
    let ext = path.extension().and_then(|s| s.to_str());
    for i in 1..10_000 {
        let new_name = match ext {
            Some(e) if !e.is_empty() => format!("{} ({}).{}", stem, i, e),
            _ => format!("{} ({})", stem, i),
        };
        let next = dest_dir.join(new_name);
        if !next.exists() {
            return next;
        }
    }
    candidate
}

fn copy_dir_recursive(src: &Path, dst: &Path, cancel: &AtomicBool) -> Result<(), String> {
    fs::create_dir_all(dst).map_err(|e| format!("Cannot create {}: {}", dst.display(), e))?;
    let read_dir = fs::read_dir(src).map_err(|e| format!("Cannot read {}: {}", src.display(), e))?;
    for item in read_dir {
        if cancel.load(Ordering::Relaxed) {
            return Err("Operation cancelled".to_string());
        }
        let entry = item.map_err(|e| e.to_string())?;
        let from = entry.path();
        let to = dst.join(entry.file_name());
        if from.is_dir() {
            copy_dir_recursive(&from, &to, cancel)?;
        } else {
            let mut r = fs::File::open(&from).map_err(|e| e.to_string())?;
            let mut w = fs::File::create(&to).map_err(|e| e.to_string())?;
            copy_with_cancel(&mut r, &mut w, cancel)?;
        }
    }
    Ok(())
}

pub fn copy_paths(
    sources: &[PathBuf],
    dest_dir: &Path,
    move_files: bool,
    cancel: &AtomicBool,
) -> Result<(), String> {
    fs::create_dir_all(dest_dir)
        .map_err(|e| format!("Cannot create {}: {}", dest_dir.display(), e))?;
    let dest_canon = fs::canonicalize(dest_dir).unwrap_or_else(|_| dest_dir.to_path_buf());

    for src in sources {
        if cancel.load(Ordering::Relaxed) {
            return Err("Operation cancelled".to_string());
        }
        let name = src
            .file_name()
            .and_then(|s| s.to_str())
            .ok_or_else(|| format!("Invalid source name: {}", src.display()))?;
        let src_canon = fs::canonicalize(src).unwrap_or_else(|_| src.to_path_buf());
        if src.is_dir() && dest_canon.starts_with(&src_canon) {
            return Err(format!("Cannot copy folder into itself: {}", src.display()));
        }
        let target = unique_dest(dest_dir, name);
        if move_files && fs::rename(src, &target).is_ok() {
            continue;
        }
        if src.is_dir() {
            copy_dir_recursive(src, &target, cancel)?;
            if move_files {
                fs::remove_dir_all(src).map_err(|e| e.to_string())?;
            }
        } else {
            let mut r = fs::File::open(src).map_err(|e| e.to_string())?;
            let mut w = fs::File::create(&target).map_err(|e| e.to_string())?;
            copy_with_cancel(&mut r, &mut w, cancel)?;
            if move_files {
                fs::remove_file(src).map_err(|e| e.to_string())?;
            }
        }
    }
    Ok(())
}

/// Strict zip-slip protection: joins `entry_path` onto `dest_dir` only if every
/// component is a normal relative path segment.
pub fn safe_join(dest_dir: &Path, entry_path: &str) -> Result<PathBuf, String> {
    if entry_path.contains('\0') {
        return Err("Invalid archive entry path (null byte)".to_string());
    }
    let normalized = entry_path.replace('\\', "/");
    let rel = Path::new(&normalized);
    let mut out = dest_dir.to_path_buf();
    for comp in rel.components() {
        match comp {
            Component::Normal(c) => out.push(c),
            Component::CurDir => {}
            Component::ParentDir | Component::RootDir | Component::Prefix(_) => {
                return Err(format!("Blocked unsafe archive path: {}", entry_path));
            }
        }
    }
    Ok(out)
}

pub fn copy_with_cancel<R: Read + ?Sized, W: Write>(
    reader: &mut R,
    writer: &mut W,
    cancel: &AtomicBool,
) -> Result<u64, String> {
    let mut buf = [0u8; 64 * 1024];
    let mut total: u64 = 0;
    loop {
        if cancel.load(Ordering::Relaxed) {
            return Err("Operation cancelled".to_string());
        }
        let n = reader.read(&mut buf).map_err(|e| e.to_string())?;
        if n == 0 {
            break;
        }
        writer.write_all(&buf[..n]).map_err(|e| e.to_string())?;
        total += n as u64;
    }
    Ok(total)
}

#[cfg(test)]
mod tests {
    use super::*;
    use tempfile::tempdir;

    #[test]
    fn zip_slip_rejected() {
        let base = Path::new("/tmp/extract");
        assert!(safe_join(base, "../evil.txt").is_err());
        assert!(safe_join(base, "a/../../evil.txt").is_err());
        assert!(safe_join(base, "/etc/passwd").is_err());
        assert!(safe_join(base, "a\\..\\evil.txt").is_err());
        assert!(safe_join(base, "dir/file.txt").is_ok());
    }

    #[test]
    fn fs_crud_roundtrip() {
        let tmp = tempdir().unwrap();
        let dir = tmp.path().join("sub");
        mkdir(&dir).unwrap();
        let file = dir.join("hello.txt");
        fs::write(&file, b"hello").unwrap();

        let entries = list_dir(&dir, false).unwrap();
        assert_eq!(entries.len(), 1);
        assert_eq!(entries[0].name, "hello.txt");

        let renamed = dir.join("world.txt");
        rename(&file, &renamed).unwrap();
        let dest = tmp.path().join("dest");
        let cancel = AtomicBool::new(false);
        copy_paths(&[renamed.clone()], &dest, false, &cancel).unwrap();
        assert!(dest.join("world.txt").exists());
        delete_paths(&[dir], &cancel).unwrap();
        assert!(!renamed.exists());
    }
}
