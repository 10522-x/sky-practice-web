import type { Config } from "@netlify/functions";
import { db } from "../../db/index.js";
import { downloadEvents } from "../../db/schema.js";
import { release } from "../../shared/release.js";

export default async (req: Request) => {
  if (req.method !== "GET") {
    return new Response("Method not allowed", { status: 405 });
  }

  await db.insert(downloadEvents).values({
    platform: release.windows.platform,
    version: release.windows.version,
  });

  return new Response(null, {
    status: 302,
    headers: { Location: `/downloads/${release.windows.fileName}` },
  });
};

export const config: Config = {
  path: "/api/download/windows",
  method: "GET",
};
