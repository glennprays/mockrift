import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";

import { comparable } from "@/features/workbench/diff";
import { ChangesDialog } from "@/features/workbench/SaveFlow";

describe("comparable", () => {
  it("ignores key order, ids and bookkeeping so only real edits differ", () => {
    const live = { id: "a", updatedBy: "CI", touchedRevision: 3, path: "/orders", method: "GET", responses: [{ id: "r1", status: 200 }] };
    const mine = { method: "GET", path: "/orders", responses: [{ status: 200, id: "other-id" }], updatedAt: "now" };
    expect(comparable(mine)).toBe(comparable(live));
  });
});

describe("ChangesDialog", () => {
  it("marks the line that is live and the line that is yours", () => {
    render(<ChangesDialog live={{ path: "/orders", name: "CI" }} mine={{ path: "/orders/mine", name: "CI" }} onClose={() => undefined} />);
    const changes = screen.getByLabelText("Changes");
    expect(changes).toHaveTextContent('- "path": "/orders"');
    expect(changes).toHaveTextContent('+ "path": "/orders/mine"');
    expect(changes.textContent).not.toContain('- "name"');
  });

  it("says so when there is nothing to compare", () => {
    render(<ChangesDialog live={{ path: "/x", id: "1" }} mine={{ path: "/x", id: "2" }} onClose={() => undefined} />);
    expect(screen.getByText("Your version has no differences from what is live now.")).toBeInTheDocument();
  });
});
