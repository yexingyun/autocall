CREATE TABLE app_releases (
    version_code INTEGER PRIMARY KEY CHECK (version_code > 0),
    version_name VARCHAR(80) NOT NULL,
    download_url TEXT NOT NULL,
    release_notes TEXT NOT NULL DEFAULT '',
    published_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
