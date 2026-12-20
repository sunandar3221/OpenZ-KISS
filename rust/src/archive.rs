use crate::format::{strip_extension, ArchiveFormat};
use crate::fs::{copy_with_cancel, safe_join};
use bzip2::read::BzDecoder;
use bzip2::write::BzEncoder;
use bzip2::Compression as BzCompression;
use flate2::read::GzDecoder;
use flate2::write::GzEncoder;
use flate2::Compression as GzCompression;
use serde::Serialize;
use sevenz_rust2::encoder_options::{AesEncoderOptions, Lzma2Options};
use sevenz_rust2::{ArchiveReader as SevenZReader, ArchiveWriter as SevenZWriter, Password};
use std::fs::{self, File};
use std::io::{BufReader, BufWriter, Cursor, Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use zip::result::ZipError;
use zip::write::SimpleFileOptions;
use zip::{AesMode, CompressionMethod, ZipArchive, ZipWriter};

#[derive(Debug, Clone, Serialize)]
pub struct ArchiveEntry {
    pub path: String,
    pub name: String,
    pub is_dir: bool,
    pub size: u64,
    pub compressed_size: u64,
    pub encrypted: bool,
}

#[derive(Debug)]
pub enum ArchiveError {
    PasswordRequired,
    WrongPassword,
    Cancelled,
    Unsupported(String),
    Io(String),
}

impl ArchiveError {
    pub fn code(&self) -> &'static str {
        match self {
            ArchiveError::PasswordRequired => "PASSWORD_REQUIRED",
            ArchiveError::WrongPassword => "WRONG_PASSWORD",
            ArchiveError::Cancelled => "CANCELLED",
            ArchiveError::Unsupported(_) => "UNSUPPORTED",
            ArchiveError::Io(_) => "IO_ERROR",
        }
    }

    pub fn message(&self) -> String {
        match self {
            ArchiveError::PasswordRequired => "Password required".to_string(),
            ArchiveError::WrongPassword => "Wrong password".to_string(),
            ArchiveError::Cancelled => "Operation cancelled".to_string(),
            ArchiveError::Unsupported(m) | ArchiveError::Io(m) => m.clone(),
        }
    }
}

fn normalize_entry_path(raw: &str) -> String {
    raw.replace('\\', "/").trim_start_matches("./").to_string()
}

fn entry_base_name(path: &str) -> String {
    path.trim_end_matches('/')
        .rsplit('/')
        .next()
        .unwrap_or(path)
        .to_string()
}

fn non_empty_pw(password: Option<&str>) -> Option<&str> {
    password.filter(|s| !s.is_empty())
}

fn map_7z_err(err: impl std::fmt::Display, had_password: bool) -> ArchiveError {
    let msg = err.to_string();
    let lower = msg.to_ascii_lowercase();
    if lower.contains("password") || lower.contains("encrypted") || lower.contains("wrong") {
        if had_password {
            ArchiveError::WrongPassword
        } else {
            ArchiveError::PasswordRequired
        }
    } else {
        ArchiveError::Io(msg)
    }
}

fn read_xz_to_vec(path: &Path) -> Result<Vec<u8>, ArchiveError> {
    let f = File::open(path).map_err(|e| ArchiveError::Io(e.to_string()))?;
    let mut reader = BufReader::new(f);
    let mut out = Vec::new();
    lzma_rs::xz_decompress(&mut reader, &mut out).map_err(|e| ArchiveError::Io(e.to_string()))?;
    Ok(out)
}

pub fn list_archive(
    path: &Path,
    format: ArchiveFormat,
    password: Option<&str>,
) -> Result<Vec<ArchiveEntry>, ArchiveError> {
    match format {
        ArchiveFormat::Zip => list_zip(path),
        ArchiveFormat::SevenZip => list_7z(path, password),
        ArchiveFormat::Tar | ArchiveFormat::TarGz | ArchiveFormat::TarBz2 | ArchiveFormat::TarXz => {
            list_tar(path, format)
        }
        ArchiveFormat::Gzip | ArchiveFormat::Bzip2 | ArchiveFormat::Xz => {
            let file_name = path.file_name().and_then(|s| s.to_str()).unwrap_or("file");
            let name = strip_extension(file_name);
            let compressed = fs::metadata(path).map(|m| m.len()).unwrap_or(0);
            Ok(vec![ArchiveEntry {
                path: name.clone(),
                name,
                is_dir: false,
                size: 0,
                compressed_size: compressed,
                encrypted: false,
            }])
        }
    }
}

fn list_zip(path: &Path) -> Result<Vec<ArchiveEntry>, ArchiveError> {
    let file = File::open(path).map_err(|e| ArchiveError::Io(e.to_string()))?;
    let mut archive = ZipArchive::new(BufReader::new(file))
        .map_err(|e| ArchiveError::Io(e.to_string()))?;
    let mut out = Vec::with_capacity(archive.len());
    for i in 0..archive.len() {
        let entry = archive
            .by_index_raw(i)
            .map_err(|e| ArchiveError::Io(e.to_string()))?;
        let raw_path = normalize_entry_path(entry.name());
        if raw_path.is_empty() {
            continue;
        }
        let is_dir = entry.is_dir() || raw_path.ends_with('/');
        out.push(ArchiveEntry {
            name: entry_base_name(&raw_path),
            path: raw_path,
            is_dir,
            size: entry.size(),
            compressed_size: entry.compressed_size(),
            encrypted: entry.encrypted(),
        });
    }
    Ok(out)
}

fn list_7z(path: &Path, password: Option<&str>) -> Result<Vec<ArchiveEntry>, ArchiveError> {
    let pw = match non_empty_pw(password) {
        Some(p) => Password::from(p),
        None => Password::empty(),
    };
    let reader = SevenZReader::open(path, pw)
        .map_err(|e| map_7z_err(e, non_empty_pw(password).is_some()))?;
    let mut out = Vec::new();
    for entry in &reader.archive().files {
        let raw_path = normalize_entry_path(entry.name());
        if raw_path.is_empty() {
            continue;
        }
        out.push(ArchiveEntry {
            name: entry_base_name(&raw_path),
            path: raw_path,
            is_dir: entry.is_directory(),
            size: entry.size(),
            compressed_size: entry.compressed_size(),
            encrypted: false,
        });
    }
    Ok(out)
}

fn open_tar_reader(path: &Path, format: ArchiveFormat) -> Result<Box<dyn Read>, ArchiveError> {
    match format {
        ArchiveFormat::Tar => {
            let f = File::open(path).map_err(|e| ArchiveError::Io(e.to_string()))?;
            Ok(Box::new(BufReader::new(f)))
        }
        ArchiveFormat::TarGz => {
            let f = File::open(path).map_err(|e| ArchiveError::Io(e.to_string()))?;
            Ok(Box::new(GzDecoder::new(BufReader::new(f))))
        }
        ArchiveFormat::TarBz2 => {
            let f = File::open(path).map_err(|e| ArchiveError::Io(e.to_string()))?;
            Ok(Box::new(BzDecoder::new(BufReader::new(f))))
        }
        ArchiveFormat::TarXz => {
            let bytes = read_xz_to_vec(path)?;
            Ok(Box::new(Cursor::new(bytes)))
        }
        _ => Err(ArchiveError::Unsupported("Not a TAR archive".to_string())),
    }
}

fn list_tar(path: &Path, format: ArchiveFormat) -> Result<Vec<ArchiveEntry>, ArchiveError> {
    let reader = open_tar_reader(path, format)?;
    let mut archive = tar::Archive::new(reader);
    let mut out = Vec::new();
    let entries = archive.entries().map_err(|e| ArchiveError::Io(e.to_string()))?;
    for item in entries {
        let entry = item.map_err(|e| ArchiveError::Io(e.to_string()))?;
        let raw_path = entry
            .path()
            .map_err(|e| ArchiveError::Io(e.to_string()))?
            .to_string_lossy()
            .to_string();
        let norm = normalize_entry_path(&raw_path);
        if norm.is_empty() {
            continue;
        }
        let is_dir = entry.header().entry_type().is_dir();
        let size = entry.header().size().unwrap_or(0);
        out.push(ArchiveEntry {
            name: entry_base_name(&norm),
            path: norm,
            is_dir,
            size,
            compressed_size: size,
            encrypted: false,
        });
    }
    Ok(out)
}

pub fn extract_archive(
    path: &Path,
    format: ArchiveFormat,
    dest_dir: &Path,
    password: Option<&str>,
    only_entry: Option<&str>,
    cancel: &AtomicBool,
) -> Result<u64, ArchiveError> {
    fs::create_dir_all(dest_dir).map_err(|e| ArchiveError::Io(e.to_string()))?;
    let target_filter = only_entry
        .filter(|s| !s.is_empty())
        .map(normalize_entry_path);
    match format {
        ArchiveFormat::Zip => extract_zip(path, dest_dir, password, target_filter.as_deref(), cancel),
        ArchiveFormat::SevenZip => {
            extract_7z(path, dest_dir, password, target_filter.as_deref(), cancel)
        }
        ArchiveFormat::Tar | ArchiveFormat::TarGz | ArchiveFormat::TarBz2 | ArchiveFormat::TarXz => {
            extract_tar(path, format, dest_dir, target_filter.as_deref(), cancel)
        }
        ArchiveFormat::Gzip | ArchiveFormat::Bzip2 | ArchiveFormat::Xz => {
            extract_single_stream(path, format, dest_dir, cancel)
        }
    }
}

fn extract_zip(
    path: &Path,
    dest_dir: &Path,
    password: Option<&str>,
    only_entry: Option<&str>,
    cancel: &AtomicBool,
) -> Result<u64, ArchiveError> {
    let file = File::open(path).map_err(|e| ArchiveError::Io(e.to_string()))?;
    let mut archive = ZipArchive::new(BufReader::new(file))
        .map_err(|e| ArchiveError::Io(e.to_string()))?;
    let pw = non_empty_pw(password);
    let mut count: u64 = 0;

    for i in 0..archive.len() {
        if cancel.load(Ordering::Relaxed) {
            return Err(ArchiveError::Cancelled);
        }
        let mut entry = match pw {
            Some(p) => archive.by_index_decrypt(i, p.as_bytes()),
            None => archive.by_index(i),
        }
        .map_err(|e| match e {
            ZipError::UnsupportedArchive(msg) if msg.to_ascii_lowercase().contains("password") => {
                ArchiveError::PasswordRequired
            }
            ZipError::InvalidPassword => {
                if pw.is_some() {
                    ArchiveError::WrongPassword
                } else {
                    ArchiveError::PasswordRequired
                }
            }
            other => ArchiveError::Io(other.to_string()),
        })?;

        let norm = normalize_entry_path(entry.name());
        if let Some(only) = only_entry {
            if norm.trim_end_matches('/') != only.trim_end_matches('/') {
                continue;
            }
        }
        let out_path = safe_join(dest_dir, &norm).map_err(ArchiveError::Io)?;
        if entry.is_dir() || norm.ends_with('/') {
            fs::create_dir_all(&out_path).map_err(|e| ArchiveError::Io(e.to_string()))?;
        } else {
            if let Some(parent) = out_path.parent() {
                fs::create_dir_all(parent).map_err(|e| ArchiveError::Io(e.to_string()))?;
            }
            let mut out = File::create(&out_path).map_err(|e| ArchiveError::Io(e.to_string()))?;
            copy_with_cancel(&mut entry, &mut out, cancel).map_err(|e| {
                if e == "Operation cancelled" {
                    ArchiveError::Cancelled
                } else {
                    ArchiveError::Io(e)
                }
            })?;
            count += 1;
        }
    }
    Ok(count)
}

fn extract_7z(
    path: &Path,
    dest_dir: &Path,
    password: Option<&str>,
    only_entry: Option<&str>,
    cancel: &AtomicBool,
) -> Result<u64, ArchiveError> {
    let pw = match non_empty_pw(password) {
        Some(p) => Password::from(p),
        None => Password::empty(),
    };
    let had_pw = non_empty_pw(password).is_some();
    let mut reader = SevenZReader::open(path, pw).map_err(|e| map_7z_err(e, had_pw))?;
    let mut count: u64 = 0;

    reader
        .for_each_entries(|entry, data| {
            if cancel.load(Ordering::Relaxed) {
                return Err(sevenz_rust2::Error::Other("CANCELLED".into()));
            }
            let norm = normalize_entry_path(entry.name());
            if let Some(only) = only_entry {
                if norm.trim_end_matches('/') != only.trim_end_matches('/') {
                    return Ok(true);
                }
            }
            let out_path = safe_join(dest_dir, &norm)
                .map_err(|e| sevenz_rust2::Error::Other(e.into()))?;
            if entry.is_directory() {
                fs::create_dir_all(&out_path)?;
            } else {
                if let Some(parent) = out_path.parent() {
                    fs::create_dir_all(parent)?;
                }
                let mut out = File::create(&out_path)?;
                copy_with_cancel(data, &mut out, cancel)
                    .map_err(|e| sevenz_rust2::Error::Other(e.into()))?;
                count += 1;
            }
            Ok(true)
        })
        .map_err(|e| {
            let msg = e.to_string();
            if msg.contains("CANCELLED") || msg.contains("Operation cancelled") {
                ArchiveError::Cancelled
            } else {
                map_7z_err(e, had_pw)
            }
        })?;
    Ok(count)
}

fn extract_tar(
    path: &Path,
    format: ArchiveFormat,
    dest_dir: &Path,
    only_entry: Option<&str>,
    cancel: &AtomicBool,
) -> Result<u64, ArchiveError> {
    let reader = open_tar_reader(path, format)?;
    let mut archive = tar::Archive::new(reader);
    let mut count: u64 = 0;
    let entries = archive.entries().map_err(|e| ArchiveError::Io(e.to_string()))?;
    for item in entries {
        if cancel.load(Ordering::Relaxed) {
            return Err(ArchiveError::Cancelled);
        }
        let mut entry = item.map_err(|e| ArchiveError::Io(e.to_string()))?;
        let raw_path = entry
            .path()
            .map_err(|e| ArchiveError::Io(e.to_string()))?
            .to_string_lossy()
            .to_string();
        let norm = normalize_entry_path(&raw_path);
        if let Some(only) = only_entry {
            if norm.trim_end_matches('/') != only.trim_end_matches('/') {
                continue;
            }
        }
        let out_path = safe_join(dest_dir, &norm).map_err(ArchiveError::Io)?;
        if entry.header().entry_type().is_dir() {
            fs::create_dir_all(&out_path).map_err(|e| ArchiveError::Io(e.to_string()))?;
        } else {
            if let Some(parent) = out_path.parent() {
                fs::create_dir_all(parent).map_err(|e| ArchiveError::Io(e.to_string()))?;
            }
            let mut out = File::create(&out_path).map_err(|e| ArchiveError::Io(e.to_string()))?;
            copy_with_cancel(&mut entry, &mut out, cancel).map_err(|e| {
                if e == "Operation cancelled" {
                    ArchiveError::Cancelled
                } else {
                    ArchiveError::Io(e)
                }
            })?;
            count += 1;
        }
    }
    Ok(count)
}

fn extract_single_stream(
    path: &Path,
    format: ArchiveFormat,
    dest_dir: &Path,
    cancel: &AtomicBool,
) -> Result<u64, ArchiveError> {
    let file_name = path.file_name().and_then(|s| s.to_str()).unwrap_or("output");
    let out_name = strip_extension(file_name);
    let out_path = safe_join(dest_dir, &out_name).map_err(ArchiveError::Io)?;
    let mut out = File::create(&out_path).map_err(|e| ArchiveError::Io(e.to_string()))?;
    let f = File::open(path).map_err(|e| ArchiveError::Io(e.to_string()))?;
    let mut reader = BufReader::new(f);

    match format {
        ArchiveFormat::Gzip => {
            let mut dec = GzDecoder::new(reader);
            copy_with_cancel(&mut dec, &mut out, cancel).map_err(ArchiveError::Io)?;
        }
        ArchiveFormat::Bzip2 => {
            let mut dec = BzDecoder::new(reader);
            copy_with_cancel(&mut dec, &mut out, cancel).map_err(ArchiveError::Io)?;
        }
        ArchiveFormat::Xz => {
            lzma_rs::xz_decompress(&mut reader, &mut out)
                .map_err(|e| ArchiveError::Io(e.to_string()))?;
        }
        _ => return Err(ArchiveError::Unsupported("Invalid stream format".to_string())),
    }
    Ok(1)
}

pub fn create_archive(
    sources: &[PathBuf],
    dest: &Path,
    format: ArchiveFormat,
    password: Option<&str>,
    level: i32,
    cancel: &AtomicBool,
) -> Result<(), ArchiveError> {
    if sources.is_empty() {
        return Err(ArchiveError::Io("No source files selected".to_string()));
    }
    if let Some(parent) = dest.parent() {
        fs::create_dir_all(parent).map_err(|e| ArchiveError::Io(e.to_string()))?;
    }
    let result = match format {
        ArchiveFormat::Zip => create_zip(sources, dest, password, level, cancel),
        ArchiveFormat::SevenZip => create_7z(sources, dest, password, level, cancel),
        ArchiveFormat::Tar | ArchiveFormat::TarGz | ArchiveFormat::TarBz2 | ArchiveFormat::TarXz => {
            create_tar(sources, dest, format, level, cancel)
        }
        ArchiveFormat::Gzip | ArchiveFormat::Bzip2 | ArchiveFormat::Xz => {
            create_single_stream(&sources[0], dest, format, level, cancel)
        }
    };
    if result.is_err() {
        let _ = fs::remove_file(dest);
    }
    result
}

fn collect_files(root: &Path, prefix: &str, out: &mut Vec<(PathBuf, String, bool)>) -> Result<(), ArchiveError> {
    if root.is_dir() {
        out.push((root.to_path_buf(), format!("{}/", prefix.trim_end_matches('/')), true));
        let rd = fs::read_dir(root).map_err(|e| ArchiveError::Io(e.to_string()))?;
        for item in rd {
            let entry = item.map_err(|e| ArchiveError::Io(e.to_string()))?;
            let child = entry.path();
            let name = entry.file_name().to_string_lossy().to_string();
            let child_rel = format!("{}/{}", prefix.trim_end_matches('/'), name);
            collect_files(&child, &child_rel, out)?;
        }
    } else {
        out.push((root.to_path_buf(), prefix.to_string(), false));
    }
    Ok(())
}

fn create_zip(
    sources: &[PathBuf],
    dest: &Path,
    password: Option<&str>,
    level: i32,
    cancel: &AtomicBool,
) -> Result<(), ArchiveError> {
    let file = File::create(dest).map_err(|e| ArchiveError::Io(e.to_string()))?;
    let mut writer = ZipWriter::new(BufWriter::new(file));
    let mut opts = SimpleFileOptions::default()
        .compression_method(CompressionMethod::Deflated)
        .compression_level(Some(level.clamp(0, 9) as i64));
    if let Some(pw) = non_empty_pw(password) {
        opts = opts.with_aes_encryption(AesMode::Aes256, pw);
    }

    let mut items = Vec::new();
    for src in sources {
        let name = src
            .file_name()
            .and_then(|s| s.to_str())
            .ok_or_else(|| ArchiveError::Io("Invalid source name".to_string()))?;
        collect_files(src, name, &mut items)?;
    }

    for (path, rel, is_dir) in items {
        if cancel.load(Ordering::Relaxed) {
            return Err(ArchiveError::Cancelled);
        }
        if is_dir {
            writer
                .add_directory(&rel, opts)
                .map_err(|e| ArchiveError::Io(e.to_string()))?;
        } else {
            writer
                .start_file(&rel, opts)
                .map_err(|e| ArchiveError::Io(e.to_string()))?;
            let mut r = File::open(&path).map_err(|e| ArchiveError::Io(e.to_string()))?;
            copy_with_cancel(&mut r, &mut writer, cancel).map_err(|e| {
                if e == "Operation cancelled" {
                    ArchiveError::Cancelled
                } else {
                    ArchiveError::Io(e)
                }
            })?;
        }
    }
    writer.finish().map_err(|e| ArchiveError::Io(e.to_string()))?;
    Ok(())
}

fn create_7z(
    sources: &[PathBuf],
    dest: &Path,
    password: Option<&str>,
    level: i32,
    cancel: &AtomicBool,
) -> Result<(), ArchiveError> {
    if cancel.load(Ordering::Relaxed) {
        return Err(ArchiveError::Cancelled);
    }
    let mut writer = SevenZWriter::create(dest).map_err(|e| ArchiveError::Io(e.to_string()))?;
    let preset = level.clamp(0, 9) as u32;
    if let Some(pw) = non_empty_pw(password) {
        writer.set_content_methods(vec![
            AesEncoderOptions::new(pw.into()).into(),
            Lzma2Options::with_preset(preset).into(),
        ]);
    } else {
        writer.set_content_methods(vec![Lzma2Options::with_preset(preset).into()]);
    }

    for src in sources {
        if cancel.load(Ordering::Relaxed) {
            return Err(ArchiveError::Cancelled);
        }
        let base_name = src
            .file_name()
            .and_then(|s| s.to_str())
            .ok_or_else(|| ArchiveError::Io("Invalid source name".to_string()))?;
        let mut items = Vec::new();
        collect_files(src, base_name, &mut items)?;
        for (path, rel, is_dir) in items {
            if cancel.load(Ordering::Relaxed) {
                return Err(ArchiveError::Cancelled);
            }
            if is_dir {
                continue;
            }
            let entry = sevenz_rust2::ArchiveEntry::from_path(&path, rel);
            let f = File::open(&path).map_err(|e| ArchiveError::Io(e.to_string()))?;
            writer
                .push_archive_entry(entry, Some(f))
                .map_err(|e| ArchiveError::Io(e.to_string()))?;
        }
    }
    writer.finish().map_err(|e| ArchiveError::Io(e.to_string()))?;
    Ok(())
}

fn append_tar_sources<W: Write>(
    builder: &mut tar::Builder<W>,
    sources: &[PathBuf],
    cancel: &AtomicBool,
) -> Result<(), ArchiveError> {
    for src in sources {
        if cancel.load(Ordering::Relaxed) {
            return Err(ArchiveError::Cancelled);
        }
        let name = src
            .file_name()
            .and_then(|s| s.to_str())
            .ok_or_else(|| ArchiveError::Io("Invalid source name".to_string()))?;
        if src.is_dir() {
            builder
                .append_dir_all(name, src)
                .map_err(|e| ArchiveError::Io(e.to_string()))?;
        } else {
            builder
                .append_path_with_name(src, name)
                .map_err(|e| ArchiveError::Io(e.to_string()))?;
        }
    }
    Ok(())
}

fn create_tar(
    sources: &[PathBuf],
    dest: &Path,
    format: ArchiveFormat,
    level: i32,
    cancel: &AtomicBool,
) -> Result<(), ArchiveError> {
    let clamped = level.clamp(0, 9) as u32;
    match format {
        ArchiveFormat::Tar => {
            let f = File::create(dest).map_err(|e| ArchiveError::Io(e.to_string()))?;
            let mut builder = tar::Builder::new(BufWriter::new(f));
            append_tar_sources(&mut builder, sources, cancel)?;
            builder.finish().map_err(|e| ArchiveError::Io(e.to_string()))?;
        }
        ArchiveFormat::TarGz => {
            let f = File::create(dest).map_err(|e| ArchiveError::Io(e.to_string()))?;
            let enc = GzEncoder::new(BufWriter::new(f), GzCompression::new(clamped));
            let mut builder = tar::Builder::new(enc);
            append_tar_sources(&mut builder, sources, cancel)?;
            let enc = builder
                .into_inner()
                .map_err(|e| ArchiveError::Io(e.to_string()))?;
            enc.finish().map_err(|e| ArchiveError::Io(e.to_string()))?;
        }
        ArchiveFormat::TarBz2 => {
            let f = File::create(dest).map_err(|e| ArchiveError::Io(e.to_string()))?;
            let enc = BzEncoder::new(BufWriter::new(f), BzCompression::new(clamped.max(1)));
            let mut builder = tar::Builder::new(enc);
            append_tar_sources(&mut builder, sources, cancel)?;
            let enc = builder
                .into_inner()
                .map_err(|e| ArchiveError::Io(e.to_string()))?;
            enc.finish().map_err(|e| ArchiveError::Io(e.to_string()))?;
        }
        ArchiveFormat::TarXz => {
            let mut tar_buf = Vec::new();
            {
                let mut builder = tar::Builder::new(&mut tar_buf);
                append_tar_sources(&mut builder, sources, cancel)?;
                builder.finish().map_err(|e| ArchiveError::Io(e.to_string()))?;
            }
            let f = File::create(dest).map_err(|e| ArchiveError::Io(e.to_string()))?;
            let mut writer = BufWriter::new(f);
            let mut cursor = Cursor::new(tar_buf);
            lzma_rs::xz_compress(&mut cursor, &mut writer)
                .map_err(|e| ArchiveError::Io(e.to_string()))?;
        }
        _ => return Err(ArchiveError::Unsupported("Not a TAR format".to_string())),
    }
    Ok(())
}

fn create_single_stream(
    src: &Path,
    dest: &Path,
    format: ArchiveFormat,
    level: i32,
    cancel: &AtomicBool,
) -> Result<(), ArchiveError> {
    if src.is_dir() {
        return Err(ArchiveError::Unsupported(
            "Single-stream compression supports one file only".to_string(),
        ));
    }
    let clamped = level.clamp(0, 9) as u32;
    let f_in = File::open(src).map_err(|e| ArchiveError::Io(e.to_string()))?;
    let mut reader = BufReader::new(f_in);
    let f_out = File::create(dest).map_err(|e| ArchiveError::Io(e.to_string()))?;
    let writer = BufWriter::new(f_out);

    match format {
        ArchiveFormat::Gzip => {
            let mut enc = GzEncoder::new(writer, GzCompression::new(clamped));
            copy_with_cancel(&mut reader, &mut enc, cancel).map_err(ArchiveError::Io)?;
            enc.finish().map_err(|e| ArchiveError::Io(e.to_string()))?;
        }
        ArchiveFormat::Bzip2 => {
            let mut enc = BzEncoder::new(writer, BzCompression::new(clamped.max(1)));
            copy_with_cancel(&mut reader, &mut enc, cancel).map_err(ArchiveError::Io)?;
            enc.finish().map_err(|e| ArchiveError::Io(e.to_string()))?;
        }
        ArchiveFormat::Xz => {
            let mut w = writer;
            lzma_rs::xz_compress(&mut reader, &mut w)
                .map_err(|e| ArchiveError::Io(e.to_string()))?;
        }
        _ => return Err(ArchiveError::Unsupported("Invalid stream format".to_string())),
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use tempfile::tempdir;

    #[test]
    fn roundtrip_zip_and_aes() {
        let tmp = tempdir().unwrap();
        let src = tmp.path().join("hello.txt");
        fs::write(&src, b"openz-kiss").unwrap();
        let cancel = AtomicBool::new(false);

        let zip_path = tmp.path().join("test.zip");
        create_archive(&[src.clone()], &zip_path, ArchiveFormat::Zip, None, 6, &cancel).unwrap();
        let list = list_archive(&zip_path, ArchiveFormat::Zip, None).unwrap();
        assert_eq!(list.len(), 1);
        assert_eq!(list[0].name, "hello.txt");
        assert!(!list[0].encrypted);

        let out_dir = tmp.path().join("out_zip");
        extract_archive(&zip_path, ArchiveFormat::Zip, &out_dir, None, None, &cancel).unwrap();
        assert_eq!(fs::read(out_dir.join("hello.txt")).unwrap(), b"openz-kiss");

        let aes_path = tmp.path().join("secret.zip");
        create_archive(&[src], &aes_path, ArchiveFormat::Zip, Some("pw123"), 6, &cancel).unwrap();
        let aes_list = list_archive(&aes_path, ArchiveFormat::Zip, None).unwrap();
        assert!(aes_list[0].encrypted);

        let out_aes = tmp.path().join("out_aes");
        assert!(extract_archive(&aes_path, ArchiveFormat::Zip, &out_aes, None, None, &cancel).is_err());
        extract_archive(&aes_path, ArchiveFormat::Zip, &out_aes, Some("pw123"), None, &cancel).unwrap();
        assert_eq!(fs::read(out_aes.join("hello.txt")).unwrap(), b"openz-kiss");
    }

    #[test]
    fn roundtrip_tar_family() {
        let tmp = tempdir().unwrap();
        let src = tmp.path().join("data.txt");
        fs::write(&src, b"tar-payload").unwrap();
        let cancel = AtomicBool::new(false);

        for (ext, fmt) in [
            ("tar", ArchiveFormat::Tar),
            ("tar.gz", ArchiveFormat::TarGz),
            ("tar.bz2", ArchiveFormat::TarBz2),
            ("tar.xz", ArchiveFormat::TarXz),
        ] {
            let arc = tmp.path().join(format!("a.{}", ext));
            create_archive(&[src.clone()], &arc, fmt, None, 4, &cancel).unwrap();
            let list = list_archive(&arc, fmt, None).unwrap();
            assert_eq!(list.len(), 1);
            let out = tmp.path().join(format!("out_{}", ext));
            extract_archive(&arc, fmt, &out, None, None, &cancel).unwrap();
            assert_eq!(fs::read(out.join("data.txt")).unwrap(), b"tar-payload");
        }
    }

    #[test]
    fn roundtrip_7z() {
        let tmp = tempdir().unwrap();
        let src = tmp.path().join("seven.txt");
        fs::write(&src, b"sevenz-payload").unwrap();
        let cancel = AtomicBool::new(false);

        let arc = tmp.path().join("test.7z");
        create_archive(&[src], &arc, ArchiveFormat::SevenZip, None, 3, &cancel).unwrap();
        let list = list_archive(&arc, ArchiveFormat::SevenZip, None).unwrap();
        assert!(!list.is_empty());

        let out = tmp.path().join("out_7z");
        extract_archive(&arc, ArchiveFormat::SevenZip, &out, None, None, &cancel).unwrap();
        assert_eq!(fs::read(out.join("seven.txt")).unwrap(), b"sevenz-payload");
    }
}
