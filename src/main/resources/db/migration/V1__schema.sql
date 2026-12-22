CREATE TABLE title (
    id text PRIMARY KEY,
    name text NOT NULL,
    release_year integer CHECK (release_year BETWEEN 1870 AND 2100),
    description text NOT NULL,
    genres text[] NOT NULL
);

CREATE TABLE viewer (
    id text PRIMARY KEY
);

CREATE TABLE watch_history (
    viewer_id text NOT NULL REFERENCES viewer (id),
    title_id text NOT NULL REFERENCES title (id),
    watched_at timestamptz NOT NULL,
    PRIMARY KEY (viewer_id, title_id)
);
CREATE INDEX watch_history_recent ON watch_history (viewer_id, watched_at DESC, title_id);
