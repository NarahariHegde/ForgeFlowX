import { useCallback } from "react";
import { useLocation, useNavigate } from "react-router-dom";

export const CASE_PARAM = "case";

/** Opens a case in the drawer over whatever page the person is on; the URL can be shared. */
export function useOpenCase() {
  const navigate = useNavigate();
  const location = useLocation();
  return useCallback(
    (id: string, path?: string) => {
      const params = new URLSearchParams(path ? "" : location.search);
      params.set(CASE_PARAM, id);
      navigate({ pathname: path ?? location.pathname, search: `?${params.toString()}` });
    },
    [navigate, location.pathname, location.search],
  );
}

export function caseHref(id: string, path = "/maintenance"): string {
  return `${path}?${CASE_PARAM}=${encodeURIComponent(id)}`;
}
