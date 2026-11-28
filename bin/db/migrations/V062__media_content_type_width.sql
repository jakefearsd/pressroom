-- Migration: a media file's content type may be up to 255 characters
-- (Sites phase 4, documents).
--
-- pressroom_mediafile.content_type was varchar(50), and the upload rules
-- refused any longer type. The Office types are longer: a .docx is
-- application/vnd.openxmlformats-officedocument.wordprocessingml.document
-- (71 characters), a .xlsx 65, a .pptx 73. So an upload or a media import of
-- an ordinary Word, Excel or PowerPoint file was refused, which the [file]
-- card for documents, spreadsheets and slides cannot live with. 255 holds any
-- registered type (RFC 6838: a type and a subtype of at most 127 each).
--
-- Widening a varchar keeps every row and needs no rewrite. Idempotent: the
-- same ALTER again changes nothing. The JPA mapping names no length.
--
-- Prerequisites: V002__baseline_schema and V041__pressroom_rename
-- (pressroom_mediafile).

ALTER TABLE pressroom_mediafile ALTER COLUMN content_type TYPE varchar(255);
