-- The uploads.exif.stripGps site setting is gone (DR-8): an upload's GPS
-- coordinates are always recorded. Idempotent.
DELETE FROM pressroom_properties WHERE name = 'uploads.exif.stripGps';
