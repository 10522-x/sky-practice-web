CREATE TABLE "download_events" (
	"id" serial PRIMARY KEY,
	"platform" text NOT NULL,
	"version" text NOT NULL,
	"downloaded_at" timestamp DEFAULT now() NOT NULL
);
