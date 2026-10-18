import type { Config } from "@netlify/functions";
import { count, sql } from "drizzle-orm";
import { db } from "../../db/index.js";
import { downloadEvents } from "../../db/schema.js";

export default async (req: Request) => {
  if (req.method !== "GET") {
    return new Response("Method not allowed", { status: 405 });
  }

  const [totalRow] = await db.select({ value: count() }).from(downloadEvents);
  const [todayRow] = await db
    .select({ value: count() })
    .from(downloadEvents)
    .where(sql`date(${downloadEvents.downloadedAt}) = current_date`);

  return Response.json({
    downloads: Number(totalRow.value),
    today: Number(todayRow.value),
  });
};

export const config: Config = {
  path: "/api/stats",
  method: "GET",
};
