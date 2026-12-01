import type { NextConfig } from "next";

const nextConfig: NextConfig = {
  poweredByHeader: false,
  generateBuildId: async () => process.env.BUILD_REVISION?.trim() || null,
};

export default nextConfig;
