use strict; use warnings; use utf8;
use Encode qw(decode encode);
binmode(STDOUT, ":utf8");
my @files = map { decode('UTF-8', $_) } @ARGV;
my ($blocks,$issues)=(0,0);
for my $f (@files) {
  open(my $fh, "<:encoding(UTF-8)", encode('UTF-8',$f)) or next;
  my @lines = <$fh>; close $fh;
  my ($in,$start,$kind,@buf)=(0,0,'');
  for my $i (0..$#lines) {
    my $l = $lines[$i]; chomp $l;
    if (!$in && $l =~ /^```mermaid\s*$/) { $in=1; $start=$i+1; @buf=(); $kind=''; next; }
    if ($in && $l =~ /^```\s*$/) {
      $in=0; $blocks++;
      my @p;
      my ($open,$end)=(0,0);
      my $first = (grep { $_->[1] !~ /^\s*(%%|$)/ } map {[$_,$buf[$_]]} 0..$#buf)[0];
      my $k = $first ? $first->[1] : ''; $k =~ s/^\s+//; ($kind) = $k =~ /^(\w+(?:-v2)?)/; $kind//='?';
      for my $j (0..$#buf) {
        my $b = $buf[$j]; my $ln = $start+$j+1;
        my $c = () = $b =~ /"/g;
        push @p, "$ln: 따옴표 홀수: $b" if $c % 2;
        if ($b =~ /^\s*(subgraph|alt|loop|opt|par|rect|critical|break)\b/) { $open++ }
        if ($b =~ /^\s*end\s*$/) { $end++ }
        if ($kind =~ /^(flowchart|graph)$/) {
          # 따옴표 없는 노드 라벨에 괄호/특수문자
          while ($b =~ /\b[A-Za-z0-9_]+\[([^\]"][^\]]*)\]/g) { my $lab=$1; push @p, "$ln: 따옴표 없는 라벨에 특수문자: [$lab]" if $lab =~ /[()\{\}<>|]/ && $lab !~ /<br\/?>/; }
          push @p, "$ln: 'end' 노드 id 의심: $b" if $b =~ /(^|\s|-->|---)\s*end\s*(\[|\(|-->|$)/ && $b !~ /^\s*end\s*$/;
        }
        if ($kind eq 'sequenceDiagram') {
          push @p, "$ln: participant 별칭 따옴표: $b" if $b =~ /^\s*(participant|actor)\s+\S+\s+as\s+"/;
        }
      }
      push @p, "subgraph/alt/loop 열림 $open 대 end $end" if $open != $end;
      $issues += @p;
      print "[$f @ line $start, $kind] ", (@p? "문제 ".scalar(@p)."건\n   ".join("\n   ",@p)."\n" : "OK\n") if @p;
      next;
    }
    push @buf, $l if $in;
  }
}
print "mermaid blocks=$blocks issues=$issues\n";
