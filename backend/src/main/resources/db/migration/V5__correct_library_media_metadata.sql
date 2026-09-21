-- Mixkit 513 shows people pouring a warm drink by a campfire, not a meadow.
-- Match only the seeded library row so user-generated assets are untouched.
UPDATE video_assets
SET title = '篝火旁的热饮',
    duration = 20,
    scene_tags = 'free|campfire|people',
    key_elements = '篝火|热饮|露营|傍晚|人物'
WHERE source = 'library'
  AND poster = 'https://assets.mixkit.co/videos/513/513-thumb-720-0.jpg';
