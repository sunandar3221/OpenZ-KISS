use std::fs::File;
use std::io::Read;
use std::path::Path;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ArchiveFormat {
    Zip,
    SevenZip,
    Tar,
    TarGz,
    TarBz2,
    TarXz,
    Gzip,
    Bzip2,
    Xz,
}

impl ArchiveFormat {
    pub fn as_code(&self) -> &'static str {
        match self {
            ArchiveFormat::Zip => "ZIP",
            ArchiveFormat::SevenZip => "SEVEN_ZIP",
            ArchiveFormat::Tar => "TAR",
            ArchiveFormat::TarGz => "TAR_GZ",
            ArchiveFormat::TarBz2 => "TAR_BZ2",
            ArchiveFormat::TarXz => "TAR_XZ",
            ArchiveFormat::Gzip => "GZIP",
            ArchiveFormat::Bzip2 => "BZIP2",
            ArchiveFormat::Xz => "XZ",
        }
    }

    pub fn from_code(code: &str) -> Option<Self> {
        match code.trim().to_ascii_uppercase().as_str() {
            "ZIP" => Some(ArchiveFormat::Zip),
            "SEVEN_ZIP" | "7Z" => Some(ArchiveFormat::SevenZip),
            "TAR" => Some(ArchiveFormat::Tar),
            "TAR_GZ" | "TAR.GZ" | "TGZ" => Some(ArchiveFormat::TarGz),
            "TAR_BZ2" | "TAR.BZ2" | "TBZ2" | "TBZ" => Some(ArchiveFormat::TarBz2),
            "TAR_XZ" | "TAR.XZ" | "TXZ" => Some(ArchiveFormat::TarXz),
            "GZIP" | "GZ" => Some(ArchiveFormat::Gzip),
            "BZIP2" | "BZ2" => Some(ArchiveFormat::Bzip2),
            "XZ" => Some(ArchiveFormat::Xz),
            _ => None,
        }
    }

    pub fn detect_by_name(name: &str) -> Option<Self> {
        let lower = name.to_ascii_lowercase();
        if lower.ends_with(".tar.gz") || lower.ends_with(".tgz") {
            Some(ArchiveFormat::TarGz)
        } else if lower.ends_with(".tar.bz2") || lower.ends_with(".tbz2") || lower.ends_with(".tbz") {
            Some(ArchiveFormat::TarBz2)
        } else if lower.ends_with(".tar.xz") || lower.ends_with(".txz") {
            Some(ArchiveFormat::TarXz)
        } else if lower.ends_with(".tar") {
            Some(ArchiveFormat::Tar)
        } else if lower.ends_with(".zip")
            || lower.ends_with(".jar")
            || lower.ends_with(".apk")
            || lower.ends_with(".xapk")
            || lower.ends_with(".apks")
            || lower.ends_with(".apkm")
            || lower.ends_with(".epub")
            || lower.ends_with(".cbz")
        {
            Some(ArchiveFormat::Zip)
        } else if lower.ends_with(".7z") {
            Some(ArchiveFormat::SevenZip)
        } else if lower.ends_with(".gz") {
            Some(ArchiveFormat::Gzip)
        } else if lower.ends_with(".bz2") {
            Some(ArchiveFormat::Bzip2)
        } else if lower.ends_with(".xz") {
            Some(ArchiveFormat::Xz)
        } else {
            None
        }
    }

    pub fn detect_by_magic(path: &Path) -> Option<Self> {
        let mut file = File::open(path).ok()?;
        let mut buf = [0u8; 8];
        let n = file.read(&mut buf).ok()?;
        if n >= 4 && buf[0] == 0x50 && buf[1] == 0x4B && (buf[2] == 0x03 || buf[2] == 0x05) {
            Some(ArchiveFormat::Zip)
        } else if n >= 6
            && buf[0] == 0x37
            && buf[1] == 0x7A
            && buf[2] == 0xBC
            && buf[3] == 0xAF
            && buf[4] == 0x27
            && buf[5] == 0x1C
        {
            Some(ArchiveFormat::SevenZip)
        } else if n >= 2 && buf[0] == 0x1F && buf[1] == 0x8B {
            Some(ArchiveFormat::Gzip)
        } else if n >= 6 && buf[0] == 0xFD && buf[1] == 0x37 && buf[2] == 0x7A && buf[3] == 0x58 {
            Some(ArchiveFormat::Xz)
        } else if n >= 3 && buf[0] == 0x42 && buf[1] == 0x5A && buf[2] == 0x68 {
            Some(ArchiveFormat::Bzip2)
        } else {
            None
        }
    }

    pub fn detect(path: &Path) -> Option<Self> {
        let name = path.file_name().and_then(|s| s.to_str()).unwrap_or("");
        Self::detect_by_name(name).or_else(|| Self::detect_by_magic(path))
    }
}

const KNOWN_EXTS: &[&str] = &[
    ".tar.gz", ".tar.bz2", ".tar.xz", ".tgz", ".tbz2", ".tbz", ".txz", ".zip", ".7z", ".tar",
    ".gz", ".bz2", ".xz",
];

pub fn strip_extension(name: &str) -> String {
    let mut current = name.to_string();
    loop {
        let lower = current.to_ascii_lowercase();
        let matched = KNOWN_EXTS.iter().find(|ext| lower.ends_with(**ext));
        match matched {
            Some(ext) => {
                let new_len = current.len().saturating_sub(ext.len());
                if new_len == 0 {
                    break;
                }
                current.truncate(new_len);
            }
            None => break,
        }
    }
    current
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn detect_extensions() {
        assert_eq!(
            ArchiveFormat::detect_by_name("backup.TAR.GZ"),
            Some(ArchiveFormat::TarGz)
        );
        assert_eq!(
            ArchiveFormat::detect_by_name("app.apk"),
            Some(ArchiveFormat::Zip)
        );
        assert_eq!(
            ArchiveFormat::detect_by_name("data.7z"),
            Some(ArchiveFormat::SevenZip)
        );
        assert_eq!(
            ArchiveFormat::detect_by_name("notes.txz"),
            Some(ArchiveFormat::TarXz)
        );
        assert_eq!(ArchiveFormat::detect_by_name("readme.txt"), None);
    }

    #[test]
    fn strip_known_extensions() {
        assert_eq!(strip_extension("archive.tar.gz"), "archive");
        assert_eq!(strip_extension("data.7z"), "data");
        assert_eq!(strip_extension(".zip"), ".zip");
        assert_eq!(strip_extension("plain.txt"), "plain.txt");
    }
}
