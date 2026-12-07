import { JWT } from "@/routes/auth/variables";
import { prisma } from "@/database";

export type VerifiedWebSocketSession = {
  userId: string;
  deviceId: string;
};

/**
 * Verifies a client-supplied JWT against the active PostgreSQL userSessions table.
 *
 * @param token - Bearer JWT supplied in the WebSocket init payload
 * @returns Verified userId and deviceId or null if invalid/revoked
 */
export const verifyWebSocketSession = async (
  token?: string,
): Promise<VerifiedWebSocketSession | null> => {
  if (!token || typeof token !== "string") return null;

  try {
    const tokenInstance = new JWT({ token });
    const { userId, deviceId } = tokenInstance.data;
    if (!userId || !deviceId) return null;

    const session = await prisma.userSessions.findFirst({
      where: { token, userId, deviceId },
      select: { userId: true, deviceId: true },
    });

    if (!session) return null;
    return { userId: session.userId, deviceId: session.deviceId };
  } catch {
    return null;
  }
};
