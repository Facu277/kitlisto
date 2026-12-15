import { render } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { ScrollToTop } from "./ScrollToTop";

const nav = vi.hoisted(() => ({ pathname: "/kits", search: "" }));
vi.mock("next/navigation", () => ({
  usePathname: () => nav.pathname,
  useSearchParams: () => new URLSearchParams(nav.search),
}));

describe("ScrollToTop", () => {
  beforeEach(() => {
    nav.pathname = "/kits";
    nav.search = "";
  });

  it("al cambiar de pantalla o de parámetros vuelve al principio de la página", () => {
    const scrollTo = vi.spyOn(window, "scrollTo").mockImplementation(() => undefined);
    const { rerender } = render(<ScrollToTop />);
    expect(scrollTo).toHaveBeenCalledTimes(1);

    nav.pathname = "/kits/institucion/escuela-ejemplo";
    rerender(<ScrollToTop />);
    expect(scrollTo).toHaveBeenCalledTimes(2);
    expect(scrollTo).toHaveBeenLastCalledWith({ top: 0, left: 0, behavior: "instant" });

    nav.search = "ids=a,b";
    rerender(<ScrollToTop />);
    expect(scrollTo).toHaveBeenCalledTimes(3);

    rerender(<ScrollToTop />); // misma pantalla: no se mueve
    expect(scrollTo).toHaveBeenCalledTimes(3);
    scrollTo.mockRestore();
  });
});
