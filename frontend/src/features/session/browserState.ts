/**
 * What a tab remembers when it is loaded again: which workspace it showed, and payments whose
 * outcome is unknown. Nothing here gives access to anything.
 */
const WORKSPACE = 'payengine.workspace';

const PENDING = 'payengine.pending-';

export const DEVELOPMENT = 'development';

export function readShownWorkspace(): string | null {
  try {
    return sessionStorage.getItem(WORKSPACE);
  } catch {
    return null; // The browser does not allow storage.
  }
}

/** A payment that waits for its outcome belongs to one workspace and is never repeated in another. */
export function rememberShownWorkspace(workspace: string | null) {
  try {
    if (sessionStorage.getItem(WORKSPACE) === workspace) {
      return;
    }
    Object.keys(sessionStorage)
      .filter((key) => key.startsWith(PENDING))
      .forEach((key) => sessionStorage.removeItem(key));
    if (workspace === null) {
      sessionStorage.removeItem(WORKSPACE);
    } else {
      sessionStorage.setItem(WORKSPACE, workspace);
    }
  } catch {
    // See above.
  }
}
