-- Additive migration for existing MySQL installations.
CREATE TABLE IF NOT EXISTS fish_photo (
    fish_key VARCHAR(20) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    fish_id VARCHAR(20) CHARACTER SET ascii NOT NULL,
    scientific_name VARCHAR(120) NOT NULL,
    mime_type VARCHAR(30) NOT NULL,
    image_bytes MEDIUMBLOB NOT NULL,
    source_page TEXT NOT NULL,
    image_url TEXT NOT NULL,
    author_name VARCHAR(300) NOT NULL,
    license_name VARCHAR(100) NOT NULL,
    license_url TEXT NOT NULL,
    caption TEXT NOT NULL,
    sha256 CHAR(64) CHARACTER SET ascii NOT NULL,
    imported_at VARCHAR(40) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
