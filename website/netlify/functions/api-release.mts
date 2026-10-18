import type { Config } from "@netlify/functions";
import { release } from "../../shared/release.js";

export default async (req: Request) => {
  if (req.method !== "GET") {
    return new Response("Method not allowed", { status: 405 });
  }

  return Response.json(release);
};

export const config: Config = {
  path: "/api/release",
  method: "GET",
};
