-- Stores the extracted text from uploaded documents for synchronous pipeline processing.
ALTER TABLE document ADD COLUMN IF NOT EXISTS text_content TEXT;
