INSERT INTO viewer (id) VALUES ('demo-scifi'), ('demo-family'), ('demo-empty');

INSERT INTO watch_history (viewer_id, title_id, watched_at) VALUES
    ('demo-scifi', 'Q83495', '2026-12-20 19:00:00+00'),  -- The Matrix
    ('demo-scifi', 'Q184843', '2026-12-18 19:00:00+00'), -- Blade Runner
    ('demo-scifi', 'Q103569', '2026-12-17 19:00:00+00'), -- Alien
    ('demo-family', 'Q171048', '2026-12-21 19:00:00+00'), -- Toy Story
    ('demo-family', 'Q132863', '2026-12-18 19:00:00+00'), -- Finding Nemo
    ('demo-family', 'Q170035', '2026-12-15 19:00:00+00'); -- Ratatouille
