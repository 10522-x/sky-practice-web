import { pgTable, serial, text, timestamp } from "drizzle-orm/pg-core";

export const downloadEvents = pgTable("download_events", {
  id: serial().primaryKey(),
  platform: text().notNull(),
  version: text().notNull(),
  downloadedAt: timestamp("downloaded_at").notNull().defaultNow(),
});
