use strict; use warnings; use utf8;
use Encode qw(decode encode);
my $f = decode('UTF-8', $ARGV[0]);
open(my $in, "<:raw", encode('UTF-8',$f)) or die "open $!"; local $/; my $t = decode('UTF-8', <$in>); close $in;
my $ins = "# 컨테이너 표준 출력·오류를 사용자 저널로 보낸다(05 문서 7.1절). 모르는 키이면 PodmanArgs=--log-driver=journald 로 바꾼다 [확인 필요: 5.4·4.9]";
my $n = ($t =~ s/(\nNotify=healthy\n)(\n\[Service\])/$1\n$ins\nLogDriver=journald\n$2/g);
print "replaced=$n\n";
open(my $out, ">:raw", encode('UTF-8',$f)) or die "write $!"; print $out encode('UTF-8',$t); close $out;
