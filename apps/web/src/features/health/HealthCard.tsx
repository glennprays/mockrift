import { useHealth } from "@/features/health/useHealth";
import { Badge } from "@/components/ui/badge";
import {
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
} from "@/components/ui/card";

export function HealthCard() {
  const { data, isPending, isError } = useHealth();

  return (
    <Card data-testid="health-card">
      <CardHeader>
        <CardTitle>Service health</CardTitle>
        <CardDescription>
          Polls the Mockrift management API every 5 seconds.
        </CardDescription>
      </CardHeader>
      <CardContent>
        {isPending ? (
          <Badge variant="secondary" data-testid="health-loading">
            Checking…
          </Badge>
        ) : isError ? (
          <Badge variant="destructive" data-testid="health-status">
            DOWN
          </Badge>
        ) : (
          <Badge
            variant={data?.status === "UP" ? "success" : "destructive"}
            data-testid="health-status"
          >
            {data?.status ?? "UNKNOWN"}
          </Badge>
        )}
      </CardContent>
    </Card>
  );
}
